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
}
