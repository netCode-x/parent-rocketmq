package org.repo.rocketmq.service;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.message.MessageConst;
import org.apache.rocketmq.common.message.MessageExt;
import org.repo.rocketmq.entity.MessageRecord;
import org.repo.rocketmq.idempotent.MessageIdempotentService;
import org.repo.rocketmq.idempotent.MessageIdempotentService.TryStartResult;
import org.repo.rocketmq.repository.MessageRecordRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.List;

@Slf4j
@Service
public class RocketMQConsumerService {

    /**
     * Redis 幂等 key 有效期。
     * 必须大于 consumeTimeout + 重试延迟窗口。
     * 默认 consumeTimeout=15分钟，这里设置 30分钟。
     */
    private static final Duration IDEMPOTENT_TTL = Duration.ofMinutes(30);

    private final DefaultMQPushConsumer consumer;
    private final MessageRecordRepository messageRecordRepository;
    private final MessageIdempotentService idempotentService;

    public RocketMQConsumerService(DefaultMQPushConsumer consumer,
                                   MessageRecordRepository messageRecordRepository,
                                   MessageIdempotentService idempotentService) {
        this.consumer = consumer;
        this.messageRecordRepository = messageRecordRepository;
        this.idempotentService = idempotentService;
    }

    @PostConstruct
    public void init() {
        try {
            conusmerService();
        } catch (MQClientException e) {
            log.error("RocketMQ 消费者启动失败", e);
            throw new IllegalStateException("RocketMQ 消费者启动失败", e);
        }
    }

    public void conusmerService() throws MQClientException {

        consumer.registerMessageListener(new MessageListenerConcurrently() {
            @Override
            public ConsumeConcurrentlyStatus consumeMessage(List<MessageExt> msgs,
                                                            ConsumeConcurrentlyContext context) {

                for (MessageExt msg : msgs) {
                    String msgBody = new String(msg.getBody(), StandardCharsets.UTF_8);

                    // 1. 提取稳定唯一标识
                    String uniqueId = resolveUniqueId(msg);

                    // 2. Redis 幂等抢占
                    TryStartResult startResult;
                    try {
                        startResult = idempotentService.tryStart(uniqueId, IDEMPOTENT_TTL);
                    } catch (Exception redisEx) {
                        // Redis 异常时不能直接认为失败，返回重试，让 RocketMQ 稍后投递
                        log.error("Redis 幂等判断异常，稍后重试: uniqueId={}", uniqueId, redisEx);
                        return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                    }

                    if (startResult == TryStartResult.SUCCESS) {
                        log.info("消息已消费成功，忽略重复消息: uniqueId={}, body={}", uniqueId, msgBody);
                        continue;
                    }

                    if (startResult == TryStartResult.PROCESSING) {
                        log.warn("消息正在消费中，稍后重试: uniqueId={}, body={}", uniqueId, msgBody);
                        return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                    }

                    // 3. LOCKED：当前线程获得处理权，执行业务
                    try {
                        // 数据库兜底幂等
                        if (messageRecordRepository.existsByMsgId(uniqueId)) {
                            idempotentService.markSuccess(uniqueId, IDEMPOTENT_TTL);
                            log.info("数据库已存在记录，忽略重复消息: uniqueId={}", uniqueId);
                            continue;
                        }

                        // 组装并写库
                        MessageRecord record = new MessageRecord();
                        record.setMsgId(uniqueId);
                        record.setTopic(msg.getTopic());
                        record.setTags(msg.getTags());
                        record.setMsgKeys(msg.getKeys());
                        record.setBody(msgBody);
                        record.setQueueId(msg.getQueueId());
                        record.setStoreTime(new Date(msg.getStoreTimestamp()));
                        record.setConsumeTime(new Date());
                        record.setReconsumeTimes(msg.getReconsumeTimes());

                        messageRecordRepository.saveAndFlush(record);

                        idempotentService.markSuccess(uniqueId, IDEMPOTENT_TTL);
                        log.info("消息入库成功, uniqueId={}, topic={}, body={}",
                                uniqueId, msg.getTopic(), msgBody);

                    } catch (DataIntegrityViolationException dup) {
                        // 数据库唯一索引冲突：说明已被其他线程/实例消费成功
                        idempotentService.markSuccess(uniqueId, IDEMPOTENT_TTL);
                        log.warn("消息重复，数据库唯一索引冲突，忽略: uniqueId={}", uniqueId);

                    } catch (Exception e) {
                        // 业务失败：标记 FAILED，允许下次重试再次抢占
                        idempotentService.markFailed(uniqueId, IDEMPOTENT_TTL);
                        log.error("消息入库失败，稍后重试: uniqueId={}, body={}",
                                uniqueId, msgBody, e);
                        return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                    }
                }

                return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
            }
        });

        consumer.start();
        log.info("Concurrent Consumer Started.");
    }

    /**
     * 优先使用 RocketMQ 客户端生成的 UNIQ_KEY，它在重试时保持稳定；
     * 如果没有，再回退到 msgId。
     */
    private String resolveUniqueId(MessageExt msg) {
        String uniqKey = msg.getProperty(MessageConst.PROPERTY_UNIQ_CLIENT_MESSAGE_ID_KEYIDX);
        if (uniqKey != null && !uniqKey.isEmpty()) {
            return uniqKey;
        }
        return msg.getMsgId();
    }
}