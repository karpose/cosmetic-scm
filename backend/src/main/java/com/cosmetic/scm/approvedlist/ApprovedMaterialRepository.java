package com.cosmetic.scm.approvedlist;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import com.cosmetic.scm.domain.ApprovedMaterialStatus;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.SupplyMode;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ApprovedMaterialRepository extends JpaRepository<ApprovedMaterial, Long> {

    List<ApprovedMaterial> findAllByOrderByIdDesc();

    List<ApprovedMaterial> findBySupplierIdInOrderById(Collection<Long> supplierIds);

    List<ApprovedMaterial> findByItemIdInOrderById(Collection<Long> itemIds);

    /** 待签批的，按供应商合计：[supplierId, 条数]。 */
    @Query("select a.supplierId, count(a) from ApprovedMaterial a where a.status = :status group by a.supplierId order by a.supplierId")
    List<Object[]> countBySupplier(@Param("status") ApprovedMaterialStatus status);

    /**
     * 买过但名录里没有的“供应商 × 物料”：[supplierId, itemId, 最近下单日期, 没收齐的单数]。
     * 看 since 以来下的单和还没收齐的单，取消的不算。
     */
    @Query("""
            select p.supplierId, l.itemId, max(p.orderDate), sum(case when p.status in :open then 1 else 0 end)
            from PurchaseOrder p, PoLine l
            where l.poId = p.id and p.status <> :cancelled and (p.orderDate >= :since or p.status in :open)
            and not exists (select a.id from ApprovedMaterial a
                where a.supplierId = p.supplierId and a.itemId = l.itemId and a.status = :approved)
            group by p.supplierId, l.itemId
            """)
    List<Object[]> boughtButNotListed(@Param("since") LocalDate since, @Param("open") Collection<PoStatus> open,
                                      @Param("cancelled") PoStatus cancelled, @Param("approved") ApprovedMaterialStatus approved);

    /** 在用成品的生效配方里由品牌供料、名录里一家来源都没有的物料编码。 */
    @Query("""
            select distinct i.code from Bom b, BomLine l, Item fg, Item i
            where l.bomId = b.id and fg.id = b.fgItemId and i.id = l.itemId and fg.active = true and l.supplyMode = :mode
            and not exists (select a.id from ApprovedMaterial a where a.itemId = l.itemId and a.status = :approved)
            order by i.code
            """)
    List<String> bomMaterialsNotListed(@Param("mode") SupplyMode mode, @Param("approved") ApprovedMaterialStatus approved);
}
