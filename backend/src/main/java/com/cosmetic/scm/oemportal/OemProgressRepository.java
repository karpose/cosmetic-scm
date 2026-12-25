package com.cosmetic.scm.oemportal;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemProgressRepository extends JpaRepository<OemProgress, Long> {

    List<OemProgress> findByMoIdInOrderByIdAsc(Collection<Long> moIds);

    /** 一段时间内新承诺或改过的交期。 */
    List<OemProgress> findByPromiseDateIsNotNullAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(java.time.LocalDateTime from, java.time.LocalDateTime to);
}
