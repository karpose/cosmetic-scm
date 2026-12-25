package com.cosmetic.scm.sourcing;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplyTermRepository extends JpaRepository<SupplyTerm, Long> {

    List<SupplyTerm> findAllByOrderByPartnerIdAscItemIdAsc();

    List<SupplyTerm> findByItemIdIn(Collection<Long> itemIds);

    List<SupplyTerm> findByPartnerIdAndItemIdIn(Long partnerId, Collection<Long> itemIds);

    boolean existsByLeadDaysNotNull();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from SupplyTerm t where t.partnerId = :partnerId and t.itemId = :itemId")
    Optional<SupplyTerm> lockBySource(@Param("partnerId") Long partnerId, @Param("itemId") Long itemId);

    /** 导入用，按 id 顺序锁这些单位的全部登记。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from SupplyTerm t where t.partnerId in :partnerIds order by t.id")
    List<SupplyTerm> lockByPartnerIds(@Param("partnerIds") Collection<Long> partnerIds);

    /** 一段时间内下的采购单，每张单每种物料第一次到货：[供应商, 物料, 下单日, 首次收货时间]。 */
    @Query("""
            select p.supplierId, b.itemId, p.orderDate, min(b.createdAt) from Batch b, PurchaseOrder p
            where b.sourceType = com.cosmetic.scm.domain.SourceType.PO and b.sourceNo = p.poNo and b.createdAt >= :from
            and not exists (select 1 from com.cosmetic.scm.supplierreturn.SupplierReplacement x where x.batchId = b.id)
            group by p.id, p.supplierId, b.itemId, p.orderDate""")
    List<Object[]> purchaseLeads(@Param("from") LocalDateTime from);

    /** 一段时间内完工的生产单，第一批入库的时间：[生产方, 成品, 下单时间, 首次完工时间]。返工的不算。 */
    @Query("""
            select m.factoryId, m.fgItemId, m.createdAt, min(o.createdAt) from MoOutput o, MfgOrder m
            where o.moId = m.id and m.reworkOfBatchId is null and o.createdAt >= :from
            group by m.id, m.factoryId, m.fgItemId, m.createdAt""")
    List<Object[]> productionLeads(@Param("from") LocalDateTime from);
}
