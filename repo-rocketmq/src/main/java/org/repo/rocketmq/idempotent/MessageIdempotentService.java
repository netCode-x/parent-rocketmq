package org.repo.rocketmq.idempotent;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;

/**
 * 基于 Redis 的消息幂等控制。
 *
 * 状态流转：
 *   无 key       -> PROCESSING（抢占成功）
 *   PROCESSING   -> 正在消费中，返回 RECONSUME_LATER 等待重试
 *   SUCCESS      -> 已消费成功，直接忽略
 *   FAILED       -> 允许重新抢占为 PROCESSING
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageIdempotentService {

    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";

    /** Redis key 前缀 */
    private static final String KEY_PREFIX = "rocketmq:consume:";

    /**
     * 原子抢占脚本：
     * 1. key 不存在 -> 写入 PROCESSING，返回 LOCKED
     * 2. key == SUCCESS -> 返回 SUCCESS
     * 3. key == FAILED -> 覆盖为 PROCESSING，返回 LOCKED
     * 4. key == PROCESSING -> 返回 PROCESSING
     */
    private static final String TRY_START_SCRIPT =
            "local key = KEYS[1] " +
                    "local processing = ARGV[1] " +
                    "local failed = ARGV[2] " +
                    "local ttlMs = tonumber(ARGV[3]) " +
                    "local current = redis.call('GET', key) " +
                    "if not current then " +
                    "    redis.call('SET', key, processing, 'PX', ttlMs) " +
                    "    return 'LOCKED' " +
                    "end " +
                    "if current == 'SUCCESS' then " +
                    "    return 'SUCCESS' " +
                    "end " +
                    "if current == 'FAILED' then " +
                    "    redis.call('SET', key, processing, 'PX', ttlMs) " +
                    "    return 'LOCKED' " +
                    "end " +
                    "return 'PROCESSING'";

    private static final DefaultRedisScript<String> TRY_START_REDIS_SCRIPT =
            new DefaultRedisScript<>(TRY_START_SCRIPT, String.class);

    private final StringRedisTemplate redisTemplate;

    /**
     * 幂等抢占结果
     */
    public enum TryStartResult {
        /** 抢占成功，可以执行业务 */
        LOCKED,
        /** 已经消费成功，直接忽略 */
        SUCCESS,
        /** 正在消费中，等待重试 */
        PROCESSING
    }

    /**
     * 尝试开始消费。
     *
     * @param uniqueId 消息唯一标识，如 UNIQ_KEY 或 msgId
     * @param ttl      幂等 key 有效期，必须大于 consumeTimeout + 重试窗口
     */
    public TryStartResult tryStart(String uniqueId, Duration ttl) {
        String key = buildKey(uniqueId);
        long ttlMillis = ttl.toMillis();

        String result = redisTemplate.execute(
                TRY_START_REDIS_SCRIPT,
                Collections.singletonList(key),
                STATUS_PROCESSING,
                STATUS_FAILED,
                String.valueOf(ttlMillis)
        );

        log.debug("Redis 幂等抢占: key={}, result={}", key, result);

        if ("LOCKED".equals(result)) {
            return TryStartResult.LOCKED;
        }
        if ("SUCCESS".equals(result)) {
            return TryStartResult.SUCCESS;
        }
        return TryStartResult.PROCESSING;
    }

    /**
     * 标记消费成功。保留 TTL，防止后续重复消息再次进入业务。
     */
    public void markSuccess(String uniqueId, Duration ttl) {
        redisTemplate.opsForValue().set(buildKey(uniqueId), STATUS_SUCCESS, ttl);
    }

    /**
     * 标记消费失败。下次重试时可以再次抢占执行。
     */
    public void markFailed(String uniqueId, Duration ttl) {
        redisTemplate.opsForValue().set(buildKey(uniqueId), STATUS_FAILED, ttl);
    }

    private String buildKey(String uniqueId) {
        return KEY_PREFIX + uniqueId;
    }
}