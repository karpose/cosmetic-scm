package com.cosmetic.scm.purchase;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchaseRequestOrderRepository extends JpaRepository<PurchaseRequestOrder, Long> {

    List<PurchaseRequestOrder> findByRequestLineIdIn(Collection<Long> requestLineIds);

    /** 这些采购行上的全部关联，含别的申请的。 */
    List<PurchaseRequestOrder> findByPoLineIdInOrderById(Collection<Long> poLineIds);

    /** 这张采购单满足了哪些申请，按 id 排好，照这个顺序加锁。 */
    @Query("""
            select distinct l.requestId from PurchaseRequestLine l, PurchaseRequestOrder o
            where o.requestLineId = l.id and o.poId = :poId order by l.requestId""")
    List<Long> findRequestIdsByPoId(@Param("poId") Long poId);

    /** 采购单对应的申请单号：[poId, requestNo]。 */
    @Query("""
            select distinct o.poId, r.requestNo from PurchaseRequestOrder o, PurchaseRequestLine l, PurchaseRequest r
            where l.id = o.requestLineId and r.id = l.requestId and o.poId in :poIds order by r.requestNo""")
    List<Object[]> findRequestNos(@Param("poIds") Collection<Long> poIds);
}
