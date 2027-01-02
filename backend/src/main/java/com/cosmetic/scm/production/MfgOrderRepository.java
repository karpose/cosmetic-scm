package com.cosmetic.scm.production;

import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MfgOrderRepository extends JpaRepository<MfgOrder, Long> {

    @Query("select coalesce(max(m.id), 0L) from MfgOrder m")
    long maxOrderId();

    List<MfgOrder> findByIdGreaterThan(Long id);

    interface OemOrderSummary {
        Long getFactoryId();
        Long getFgItemId();
        java.time.LocalDateTime getFirstOrderAt();
        java.time.LocalDateTime getLastOrderAt();
        Long getOrderCount();
    }

    @Query("""
            select m.factoryId as factoryId, m.productId as fgItemId,
                   min(m.createdAt) as firstOrderAt, max(m.createdAt) as lastOrderAt, count(m) as orderCount
            from MfgOrder m
            where m.moType = com.cosmetic.scm.domain.MoType.OEM and m.status <> com.cosmetic.scm.domain.MoStatus.CANCELLED
            group by m.factoryId, m.productId
            """)
    List<OemOrderSummary> summarizeOemOrders();

    interface ProductionPair {
        Long getFactoryId();
        Long getFgItemId();
        java.time.LocalDateTime getFirstIssuedAt();
        Long getOpenCount();
    }

    /** 每个成品 × 生产方：首次投产（发料）时间和没完工的单数，自产和委托都算，取消的不算。 */
    @Query("""
            select m.factoryId as factoryId, m.productId as fgItemId, min(m.issuedAt) as firstIssuedAt,
                   sum(case when m.status in (com.cosmetic.scm.domain.MoStatus.PLANNED, com.cosmetic.scm.domain.MoStatus.ISSUED) then 1L else 0L end) as openCount
            from MfgOrder m
            where m.status <> com.cosmetic.scm.domain.MoStatus.CANCELLED
            group by m.factoryId, m.productId
            """)
    List<ProductionPair> summarizeProduction();

    boolean existsByProductIdAndFactoryIdAndStatusIn(Long productId, Long factoryId, Collection<MoStatus> statuses);

    List<MfgOrder> findTop300ByOrderByIdDesc();

    List<MfgOrder> findAllByOrderByIdDesc();

    Optional<MfgOrder> findByMoNo(String moNo);

    /** 只取 id，之后要锁单子的用它，避免先把实体读进来。 */
    @Query("select m.id from MfgOrder m where m.moNo = :moNo")
    Optional<Long> findIdByMoNo(@Param("moNo") String moNo);

    List<MfgOrder> findTop50ByFactoryIdAndMoTypeOrderByIdDesc(Long factoryId, MoType moType);

    List<MfgOrder> findTop50ByMoTypeAndMoNoContainingOrderByIdDesc(MoType moType, String keyword);

    List<MfgOrder> findByStatusIn(Collection<MoStatus> statuses);

    long countByMoTypeAndStatusIn(MoType moType, Collection<MoStatus> statuses);

    List<MfgOrder> findByFactoryIdAndMoTypeAndStatusIn(Long factoryId, MoType moType, Collection<MoStatus> statuses);

    List<MfgOrder> findByFactoryIdAndMoTypeOrderByIdDesc(Long factoryId, MoType moType);

    /** 状态流转前先锁行：并发时第二个请求排队，读到新状态后按业务规则拒绝。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from MfgOrder x where x.id = :id")
    Optional<MfgOrder> lockById(@Param("id") Long id);

    List<MfgOrder> findByMoTypeAndStatusIn(MoType moType, Collection<MoStatus> statuses);

    List<MfgOrder> findByMoTypeAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(MoType moType, java.time.LocalDateTime from, java.time.LocalDateTime to);

    @Query("""
            select m from MfgOrder m where m.moType = :type and m.status <> :cancelled
              and m.createdAt < :end and (coalesce(m.completedAt, m.scrappedAt) is null or coalesce(m.completedAt, m.scrappedAt) >= :start)
            order by m.id
            """)
    List<MfgOrder> overlappingOrders(@Param("type") MoType type, @Param("cancelled") MoStatus cancelled,
                                     @Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    List<MfgOrder> findByMoTypeAndCompletedAtGreaterThanEqualAndCompletedAtLessThan(MoType moType, java.time.LocalDateTime from, java.time.LocalDateTime to);

    List<MfgOrder> findByMoTypeAndScrappedAtGreaterThanEqualAndScrappedAtLessThan(MoType moType, java.time.LocalDateTime from, java.time.LocalDateTime to);

    List<MfgOrder> findByMoNoIn(Collection<String> moNos);

    /** 分段生产、还没完工的单子：料体用量按成品净含量折算，这时不能改净含量。 */
    @Query("""
            select count(m) > 0 from MfgOrder m
            where m.productId = :productId and m.stage <> com.cosmetic.scm.domain.MoStage.WHOLE
              and m.status in (com.cosmetic.scm.domain.MoStatus.PLANNED, com.cosmetic.scm.domain.MoStatus.ISSUED)
            """)
    boolean existsStagedOpen(@Param("productId") Long productId);

    /** 这些产品还没完成的生产单，配制料体的也算。 */
    List<MfgOrder> findByProductIdInAndStatusInOrderByIdAsc(Collection<Long> productIds, Collection<MoStatus> statuses);

    /** 召回停产：这些成品还没完成的生产单。 */
    List<MfgOrder> findByFgItemIdInAndStatusInOrderByIdAsc(Collection<Long> fgItemIds, Collection<MoStatus> statuses);

    List<MfgOrder> findByReworkOfBatchIdInAndStatusInOrderById(Collection<Long> batchIds, Collection<MoStatus> statuses);

    /** 这批不合格成品已经下了返工单、还没发料的数量。 */
    @Query("select coalesce(sum(m.plannedQty), 0) from MfgOrder m where m.reworkOfBatchId = :batchId and m.status = com.cosmetic.scm.domain.MoStatus.PLANNED")
    java.math.BigDecimal plannedRework(@Param("batchId") Long batchId);

    List<MfgOrder> findByReworkOfBatchIdIsNotNullAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(java.time.LocalDateTime from, java.time.LocalDateTime to);

    List<MfgOrder> findByStatusInOrderByIdDesc(Collection<MoStatus> statuses);

    List<MfgOrder> findByApprovalStatusAndStatusOrderById(com.cosmetic.scm.domain.PoApproval approvalStatus, MoStatus status);
}
