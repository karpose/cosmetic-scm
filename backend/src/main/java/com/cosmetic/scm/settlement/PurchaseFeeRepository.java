package com.cosmetic.scm.settlement;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import com.cosmetic.scm.domain.FeeStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchaseFeeRepository extends JpaRepository<PurchaseFee, Long> {

    List<PurchaseFee> findTop300ByOrderByIdDesc();

    List<PurchaseFee> findAllByOrderByIdDesc();

    List<PurchaseFee> findByStatusOrderById(FeeStatus status);

    List<PurchaseFee> findByStatementId(Long statementId);

    /** 这些单位没作废的杂费，查有没有重复登记。 */
    List<PurchaseFee> findByPartnerIdInAndStatusNotOrderById(Collection<Long> partnerIds, FeeStatus status);

    /** 审批很久还没进对账单的。 */
    @Query("""
            select f from PurchaseFee f where f.status = com.cosmetic.scm.domain.FeeStatus.APPROVED
              and f.statementId is null and f.approvedAt < :before order by f.id""")
    List<PurchaseFee> findUnbilledBefore(@Param("before") LocalDateTime before);

    /** 这家单位已审批、发生在截止日以前、还没进对账单的。 */
    @Query("""
            select f from PurchaseFee f where f.partnerId = :partnerId and f.status = com.cosmetic.scm.domain.FeeStatus.APPROVED
              and f.statementId is null and f.incurredOn <= :until order by f.id""")
    List<PurchaseFee> findUnbilled(@Param("partnerId") Long partnerId, @Param("until") LocalDate until);

    /** 同上，生成对账单时加锁读：和作废杂费互斥，只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select f from PurchaseFee f where f.partnerId = :partnerId and f.status = com.cosmetic.scm.domain.FeeStatus.APPROVED
              and f.statementId is null and f.incurredOn <= :until order by f.id""")
    List<PurchaseFee> lockUnbilled(@Param("partnerId") Long partnerId, @Param("until") LocalDate until);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from PurchaseFee f where f.id = :id")
    Optional<PurchaseFee> lockById(@Param("id") Long id);
}
