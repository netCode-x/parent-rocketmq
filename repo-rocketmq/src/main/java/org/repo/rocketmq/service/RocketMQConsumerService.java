package org.repo.rocketmq.service;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.message.MessageExt;
import org.repo.rocketmq.entity.MessageRecord;
import org.repo.rocketmq.repository.MessageRecordRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

@Slf4j
@Service
public class RocketMQConsumerService {

    private final DefaultMQPushConsumer consumer;
    private final MessageRecordRepository messageRecordRepository;

    public RocketMQConsumerService(DefaultMQPushConsumer consumer,
                                   MessageRecordRepository messageRecordRepository) {
        this.consumer = consumer;
        this.messageRecordRepository = messageRecordRepository;
    }

    /**
     * Spring 容器启动完成后自动启动消费者
     */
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

                // 注意：return 必须放在 for 之外，否则一批消息只处理第一条
                for (MessageExt msg : msgs) {
                    String msgBody = new String(msg.getBody(), StandardCharsets.UTF_8);

                    try {
                        // 1) 幂等：msgId 已存在直接跳过
                        if (messageRecordRepository.existsByMsgId(msg.getMsgId())) {
                            log.info("消息已存在，跳过入库: msgId={}", msg.getMsgId());
                            continue;
                        }

                        // 2) 组装实体并同步入库
                        MessageRecord record = new MessageRecord();
                        record.setMsgId(msg.getMsgId());
                        record.setTopic(msg.getTopic());
                        record.setTags(msg.getTags());
                        record.setMsgKeys(msg.getKeys());
                        record.setBody(msgBody);
                        record.setQueueId(msg.getQueueId());
                        record.setStoreTime(new Date(msg.getStoreTimestamp()));
                        record.setConsumeTime(new Date());
                        record.setReconsumeTimes(msg.getReconsumeTimes());

                        new Thread( () ->{
                            messageRecordRepository.saveAndFlush(record);
                        }).start();
                        log.info("消息入库成功, msgId={}, topic={}, body={}",
                                msg.getMsgId(), msg.getTopic(), msgBody);

                    } catch (DataIntegrityViolationException dup) {
                        // 并发场景下唯一索引冲突 → 视为已处理，不重试
                        log.warn("消息重复(唯一索引冲突)，忽略: msgId={}", msg.getMsgId());
                    } catch (Exception e) {
                        // 写库失败 → 让 RocketMQ 稍后重投
                        log.error("消息入库失败，稍后重试: msgId={}, body={}",
                                msg.getMsgId(), msgBody, e);
                        return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                    }
                }

                // 一批消息全部处理完，才确认消费成功
                return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
            }
        });
        consumer.start();
        log.info("Concurrent Consumer Started.");
    }
}