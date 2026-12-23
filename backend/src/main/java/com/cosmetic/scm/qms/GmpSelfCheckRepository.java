package com.cosmetic.scm.qms;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.SelfCheckStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GmpSelfCheckRepository extends JpaRepository<GmpSelfCheck, Long> {

    List<GmpSelfCheck> findAllByOrderByIdDesc();

    List<GmpSelfCheck> findByStatusInOrderById(Collection<SelfCheckStatus> statuses);

    Optional<GmpSelfCheck> findFirstByStatusOrderByApprovedAtDesc(SelfCheckStatus status);

    /** 截至某时最近一次签批的自查。 */
    Optional<GmpSelfCheck> findFirstByStatusAndApprovedAtLessThanOrderByApprovedAtDesc(SelfCheckStatus status, java.time.LocalDateTime before);

    /** 签批了、有产品质量安全评价（V77 起），还没报告法定代表人或反馈部门的。 */
    @Query("select x from GmpSelfCheck x where x.status = com.cosmetic.scm.domain.SelfCheckStatus.APPROVED and x.qualityEvaluation is not null and (x.receivedOn is null or x.feedbackOn is null) order by x.id")
    List<GmpSelfCheck> findUnreported();

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from GmpSelfCheck x where x.id = :id")
    Optional<GmpSelfCheck> lockById(@Param("id") Long id);

    long countByStatusAndApprovedAtGreaterThanEqualAndApprovedAtLessThan(SelfCheckStatus status, java.time.LocalDateTime from, java.time.LocalDateTime to);
}
