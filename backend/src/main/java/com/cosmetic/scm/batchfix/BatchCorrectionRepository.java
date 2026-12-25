package com.cosmetic.scm.batchfix;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BatchCorrectionRepository extends JpaRepository<BatchCorrection, Long> {
    boolean existsByOpenKey(Long batchId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from BatchCorrection c where c.id = :id and c.batchId = :batch")
    Optional<BatchCorrection> lockByIdAndBatchId(@Param("id") Long id, @Param("batch") Long batchId);

    interface Row {
        BatchCorrection getCorrection();
        String getBatchNo();
    }

    String ROWS = "select c as correction, b.batchNo as batchNo from BatchCorrection c join Batch b on b.id = c.batchId ";

    @Query(ROWS + "order by c.id desc")
    List<Row> listAll();

    @Query(ROWS + "where c.batchId = :id order by c.id desc")
    List<Row> history(@Param("id") Long id);

    @Query(ROWS + "where c.status = :status order by c.id")
    List<Row> byStatus(@Param("status") BatchCorrection.Status status);

    interface Shipment {
        String getCustomer();
        String getSoNo();
        String getBatchNo();
        int getThreshold();
        boolean getDirect();
    }

    @Query("""
            select distinct coalesce(s.buyerName, p.name) as customer, s.soNo as soNo, b.batchNo as batchNo,
                   p.minShelfPct as threshold, case when b.id = :id then true else false end as direct
            from SoAllocation a join SalesOrder s on s.id = a.soId join Partner p on p.id = s.customerId
            join Batch b on b.id = a.batchId
            where s.status = 'SHIPPED' and (a.batchId = :id or a.batchId in
                (select g.childBatchId from BatchGenealogy g where g.parentBatchId = :id))
            order by s.soNo, b.batchNo
            """)
    List<Shipment> shipments(@Param("id") Long id);

    interface Production {
        String getMoNo();
        String getOutputNo();
    }

    @Query("""
            select m.moNo as moNo, b.batchNo as outputNo from MfgOrder m
            left join MoOutput o on o.moId = m.id and exists (select 1 from BatchGenealogy g where g.childBatchId = o.batchId and g.parentBatchId = :id)
            left join Batch b on b.id = o.batchId
            where (select sum(i.qty) from MfgIssue i where i.moId = m.id and i.batchId = :id and i.issueType <> 'USE') > 0
            order by m.moNo, b.batchNo
            """)
    List<Production> production(@Param("id") Long id);

    interface Holding {
        String getWarehouse();
        BigDecimal getQty();
    }

    @Query("select w.name as warehouse, s.qty as qty from Stock s join Warehouse w on w.id = s.warehouseId "
            + "where s.batchId = :id and s.qty > 0 order by w.name")
    List<Holding> holdings(@Param("id") Long id);
}
