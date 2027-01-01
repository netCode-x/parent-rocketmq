package org.repo.rocketmq.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.util.Date;

/**
 * 消费到数据库的消息记录
 */
@Data
@Entity
@Table(
        name = "rocketmq_message_record",
        uniqueConstraints = @UniqueConstraint(name = "uk_msg_id", columnNames = "msg_id")
)
public class MessageRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** RocketMQ 全局唯一消息 ID，用于幂等去重 */
    @Column(name = "msg_id", nullable = false, length = 64)
    private String msgId;

    @Column(name = "topic", length = 128)
    private String topic;

    @Column(name = "tags", length = 128)
    private String tags;

    /** 注意：keys 在 MySQL 里是关键字，用 msg_keys 列名 */
    @Column(name = "msg_keys", length = 128)
    private String msgKeys;

    @Lob
    @Column(name = "body", columnDefinition = "LONGTEXT")
    private String body;

    @Column(name = "queue_id")
    private Integer queueId;

    @Column(name = "store_time")
    private Date storeTime;

    @Column(name = "consume_time")
    private Date consumeTime;

    @Column(name = "reconsume_times")
    private Integer reconsumeTimes;

    @Column(name = "created_at", updatable = false)
    private Date createdAt;

    @PrePersist
    public void prePersist() {
        Date now = new Date();
        if (this.createdAt == null) this.createdAt = now;
        if (this.consumeTime == null) this.consumeTime = now;
    }
}