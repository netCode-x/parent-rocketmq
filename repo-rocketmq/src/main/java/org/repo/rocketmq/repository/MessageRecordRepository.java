package org.repo.rocketmq.repository;

import org.repo.rocketmq.entity.MessageRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface MessageRecordRepository extends JpaRepository<MessageRecord, Long> {

    /** 幂等判断：该 msgId 是否已入库 */
    boolean existsByMsgId(String msgId);
}