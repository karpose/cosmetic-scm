package com.cosmetic.scm.storage;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.StockCheckResult;

public interface StockCheckLineRepository extends JpaRepository<StockCheckLine, Long> {

    List<StockCheckLine> findByCheckIdInOrderById(Collection<Long> checkIds);

    /** 这个批次最近几次有效检查挂的偏差，新的在前：还没关的，再查到异常就并进去。 */
    @Query("""
            select l.deviationId from StockCheckLine l, StockCheck c
            where c.id = l.checkId and c.voided = false and l.batchId = :batchId and l.deviationId is not null order by l.id desc
            """)
    List<Long> deviationIdsOf(@Param("batchId") Long batchId);

    /** 有效检查里结果为 result、偏差还在 status 的行（总览待办：异常批次还没处理）。 */
    @Query("""
            select l from StockCheckLine l, StockCheck c, Deviation d
            where c.id = l.checkId and d.id = l.deviationId and c.voided = false and l.result = :result and d.status = :status order by l.id desc
            """)
    List<StockCheckLine> findByResultAndDeviationStatus(@Param("result") StockCheckResult result, @Param("status") CaseStatus status);

    /** 期间内有效检查里不正常的行，自查用。 */
    @Query("""
            select l from StockCheckLine l, StockCheck c
            where c.id = l.checkId and c.voided = false and l.result <> com.cosmetic.scm.domain.StockCheckResult.NORMAL
              and c.checkedOn between :from and :to order by l.id
            """)
    List<StockCheckLine> findProblems(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
