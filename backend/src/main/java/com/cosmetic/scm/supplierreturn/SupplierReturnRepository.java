package com.cosmetic.scm.supplierreturn;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.SupplierReturnStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierReturnRepository extends JpaRepository<SupplierReturn, Long> {

    List<SupplierReturn> findTop300ByOrderByIdDesc();

    Optional<SupplierReturn> findByReturnNo(String returnNo);

    List<SupplierReturn> findAllByOrderByIdDesc();

    List<SupplierReturn> findTop300BySupplierIdAndStatusOrderByIdDesc(Long supplierId, SupplierReturnStatus status);

    List<SupplierReturn> findByStatusOrderById(SupplierReturnStatus status);

    List<SupplierReturn> findByStatusAndShippedAtIsNullAndSupplierConfirmedAtIsNullOrderById(SupplierReturnStatus status);

    List<SupplierReturn> findByStatusAndShippedAtIsNotNullAndSupplierConfirmedAtIsNullOrderById(SupplierReturnStatus status);

    @Query("""
            select r from SupplierReturn r
            where r.supplierId = :supplierId and r.status = :done and r.shippedAt is not null and r.supplierConfirmedAt is null
            order by r.id desc
            """)
    List<SupplierReturn> findAwaitingReceipt(@Param("supplierId") Long supplierId, @Param("done") SupplierReturnStatus done);

    List<SupplierReturn> findByHandlingAndStatusAndSupplierConfirmedAtIsNotNullOrderById(com.cosmetic.scm.domain.ReturnHandling handling, SupplierReturnStatus status);

    List<SupplierReturn> findByBatchIdOrderById(Long batchId);

    List<SupplierReturn> findByBatchIdInOrderByIdDesc(Collection<Long> batchIds);

    List<SupplierReturn> findByBatchIdInAndStatus(Collection<Long> batchIds, SupplierReturnStatus status);

    List<SupplierReturn> findBySettledStatementId(Long statementId);

    /** 某供应商已退回、还没在对账单里算过的。 */
    @Query("""
            select r from SupplierReturn r
            where r.supplierId = :supplierId and r.status = :done and r.settledStatementId is null and r.signedAt < :before
            order by r.id
            """)
    List<SupplierReturn> findUnsettled(@Param("supplierId") Long supplierId, @Param("done") SupplierReturnStatus done, @Param("before") LocalDateTime before);

    /** 还在等换货的，全部供应商。 */
    @Query("""
            select r from SupplierReturn r
            where r.status = :done and r.replaceGoods = true and r.replaceClosedAt is null and r.replacedQty < r.qty
            order by r.id
            """)
    List<SupplierReturn> findAwaitingReplacement(@Param("done") SupplierReturnStatus done);

    @Query("""
            select r from SupplierReturn r
            where r.supplierId = :supplierId and r.status = :done and r.replaceGoods = true and r.replaceClosedAt is null and r.replacedQty < r.qty
            order by r.id
            """)
    List<SupplierReturn> findAwaitingReplacementOf(@Param("supplierId") Long supplierId, @Param("done") SupplierReturnStatus done);

    /** 每种物料还有多少换货没到：[itemId, 数量]。算在途用。 */
    @Query("""
            select b.itemId, sum(r.qty - r.replacedQty) from SupplierReturn r, com.cosmetic.scm.inventory.Batch b
            where b.id = r.batchId and r.status = :done and r.replaceGoods = true and r.replaceClosedAt is null and r.replacedQty < r.qty
            group by b.itemId
            """)
    List<Object[]> replacementOnTheWay(@Param("done") SupplierReturnStatus done);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from SupplierReturn x where x.id = :id")
    Optional<SupplierReturn> lockById(@Param("id") Long id);

    /** 期间内签批完成的退供，按供应商计数：[supplierId, count]。供应商绩效用。 */
    @Query("""
            select r.supplierId, count(r) from SupplierReturn r
            where r.status = :status and r.signedAt >= :from and r.signedAt < :before
            group by r.supplierId
            """)
    List<Object[]> countBySupplier(@Param("status") SupplierReturnStatus status, @Param("from") LocalDateTime from,
                                   @Param("before") LocalDateTime before);
}
