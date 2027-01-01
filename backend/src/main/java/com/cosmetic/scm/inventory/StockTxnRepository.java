package com.cosmetic.scm.inventory;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StockTxnRepository extends JpaRepository<StockTxn, Long> {

    List<StockTxn> findByBatchIdOrderByIdDesc(Long batchId);

    java.util.Optional<StockTxn> findFirstByWarehouseIdOrderByIdDesc(Long warehouseId);

    /** 一个仓库最近的流水。 */
    List<StockTxn> findTop300ByWarehouseIdInOrderByIdDesc(java.util.Collection<Long> warehouseIds);

    interface FirstTxn {
        Long getWarehouseId();
        Long getBatchId();
        LocalDateTime getFirstAt();
    }

    /** 这些批次最早什么时候进的这些仓库。 */
    @org.springframework.data.jpa.repository.Query("""
            select t.warehouseId as warehouseId, t.batchId as batchId, min(t.createdAt) as firstAt from StockTxn t
            where t.warehouseId in :warehouseIds and t.batchId in :batchIds group by t.warehouseId, t.batchId
            """)
    List<FirstTxn> firstIn(@org.springframework.data.repository.query.Param("warehouseIds") java.util.Collection<Long> warehouseIds,
                           @org.springframework.data.repository.query.Param("batchIds") java.util.Collection<Long> batchIds);

    /** 某时间之后的出库类流水（数量为负），用来判断呆滞。 */
    List<StockTxn> findByCreatedAtGreaterThanEqualAndQtyDeltaLessThan(LocalDateTime from, BigDecimal below);

    /** 按时间区间查询全部库存流水（用于台账与进销存报表导出）。 */
    List<StockTxn> findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByIdDesc(LocalDateTime from, LocalDateTime to);
}
