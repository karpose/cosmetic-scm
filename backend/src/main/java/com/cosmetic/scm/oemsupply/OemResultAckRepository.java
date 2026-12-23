package com.cosmetic.scm.oemsupply;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemResultAckRepository extends JpaRepository<OemResultAck, Long> {

    List<OemResultAck> findByFactoryIdInAndBatchIdIn(Collection<Long> factoryIds, Collection<Long> batchIds);

    /** 导出用：期间内的全部确认记录。 */
    List<OemResultAck> findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(LocalDateTime from, LocalDateTime to);
}
