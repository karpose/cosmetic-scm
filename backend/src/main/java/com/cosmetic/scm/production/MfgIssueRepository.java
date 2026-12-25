package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MfgIssueRepository extends JpaRepository<MfgIssue, Long> {

    List<MfgIssue> findByMoId(Long moId);

    List<MfgIssue> findByMoIdOrderByIdAsc(Long moId);

    List<MfgIssue> findByMoIdIn(Collection<Long> moIds);

    List<MfgIssue> findByBatchId(Long batchId);

    /** 每条发料明细都要想清楚算不算 USE：它只表示已经分批核销到成品批次，料确实发过、用过。 */
    static boolean consumed(MfgIssue i) {
        return ProductionService.USE.equals(i.getIssueType());
    }

    interface Held {
        Long getMoId();
        String getMoNo();
        BigDecimal getQty();
    }

    /** 寄存仓里这个批次还记在哪些没完工的委托单上（净发料，已减去退库和损耗）。 */
    @Query("""
            select m.id as moId, m.moNo as moNo, sum(i.qty) as qty from MfgIssue i join MfgOrder m on m.id = i.moId
            where i.batchId = :batchId and m.oemWarehouseId = :warehouseId and m.status = com.cosmetic.scm.domain.MoStatus.ISSUED
            group by m.id, m.moNo having sum(i.qty) > 0 order by m.id
            """)
    List<Held> heldInConsignment(@Param("batchId") Long batchId, @Param("warehouseId") Long warehouseId);

    interface HeldRow extends Held {
        Long getWarehouseId();
        Long getBatchId();
    }

    /** 这些寄存仓里，没完工的委托单各占用哪些批次多少。 */
    @Query("""
            select m.oemWarehouseId as warehouseId, i.batchId as batchId, m.id as moId, m.moNo as moNo, sum(i.qty) as qty
            from MfgIssue i join MfgOrder m on m.id = i.moId
            where m.oemWarehouseId in :warehouseIds and m.status = com.cosmetic.scm.domain.MoStatus.ISSUED
            group by m.oemWarehouseId, i.batchId, m.id, m.moNo having sum(i.qty) > 0 order by m.id
            """)
    List<HeldRow> heldIn(@Param("warehouseIds") Collection<Long> warehouseIds);

    /** 已经发往受托厂、还没签收的发料明细。单子完工或结束后不再要求。 */
    @Query("""
            select i from MfgIssue i join MfgOrder m on m.id = i.moId
            where i.needReceipt = true and m.status = com.cosmetic.scm.domain.MoStatus.ISSUED
              and not exists (select r.id from OemMaterialReceipt r where r.issueId = i.id)
            order by i.id
            """)
    List<MfgIssue> awaitingReceipt();
}
