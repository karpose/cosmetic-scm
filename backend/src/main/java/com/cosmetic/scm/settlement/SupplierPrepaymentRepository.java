package com.cosmetic.scm.settlement;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.PrepaymentStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierPrepaymentRepository extends JpaRepository<SupplierPrepayment, Long> {

    List<SupplierPrepayment> findTop300ByOrderByIdDesc();

    List<SupplierPrepayment> findAllByOrderByIdDesc();

    List<SupplierPrepayment> findByStatusOrderById(PrepaymentStatus status);

    List<SupplierPrepayment> findByPoIdInAndStatusNot(Collection<Long> poIds, PrepaymentStatus status);

    List<SupplierPrepayment> findByMoIdInAndStatusNot(Collection<Long> moIds, PrepaymentStatus status);

    /** 付了、还没用完的，先付的在前。 */
    @Query("""
            select p from SupplierPrepayment p where p.status = com.cosmetic.scm.domain.PrepaymentStatus.PAID
              and p.amount > p.usedAmount + p.refundedAmount order by p.paidOn, p.id""")
    List<SupplierPrepayment> findWithBalance();

    @Query("""
            select p from SupplierPrepayment p where p.partnerId = :partnerId and p.status = com.cosmetic.scm.domain.PrepaymentStatus.PAID
              and p.amount > p.usedAmount + p.refundedAmount order by p.paidOn, p.id""")
    List<SupplierPrepayment> findWithBalance(@Param("partnerId") Long partnerId);

    /** 同上，抵扣时加锁读：和另一张对账单的抵扣、供应商退回互斥。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select p from SupplierPrepayment p where p.partnerId = :partnerId and p.status = com.cosmetic.scm.domain.PrepaymentStatus.PAID
              and p.amount > p.usedAmount + p.refundedAmount order by p.paidOn, p.id""")
    List<SupplierPrepayment> lockWithBalance(@Param("partnerId") Long partnerId);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from SupplierPrepayment p where p.id = :id")
    Optional<SupplierPrepayment> lockById(@Param("id") Long id);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from SupplierPrepayment p where p.id in :ids order by p.id")
    List<SupplierPrepayment> lockByIds(@Param("ids") Collection<Long> ids);
}
