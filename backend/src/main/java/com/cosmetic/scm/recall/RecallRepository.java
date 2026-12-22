package com.cosmetic.scm.recall;

import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;

import com.cosmetic.scm.domain.CaseStatus;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RecallRepository extends JpaRepository<Recall, Long> {

    List<Recall> findTop300ByOrderByIdDesc();

    List<Recall> findAllByOrderByIdDesc();

    List<Recall> findByStatus(CaseStatus status);

    List<Recall> findByBatchIdIn(Collection<Long> batchIds);

    boolean existsByBatchIdAndStatus(Long batchId, CaseStatus status);

    /** 状态流转前先锁行：并发时第二个请求排队，读到新状态后按业务规则拒绝。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Recall x where x.id = :id")
    Optional<Recall> lockById(@Param("id") Long id);

    /** 正在停产的召回：进行中、选了停止生产、没有解除（Recall.stopActive 的同一口径）。 */
    @Query("select x from Recall x where x.itemId in :itemIds and x.status = com.cosmetic.scm.domain.CaseStatus.OPEN"
            + " and x.stopProduction = true and x.stopLiftedAt is null order by x.id")
    List<Recall> findActiveStops(@Param("itemIds") Collection<Long> itemIds);

    @Query("select x from Recall x where x.status = com.cosmetic.scm.domain.CaseStatus.OPEN"
            + " and x.stopProduction = true and x.stopLiftedAt is null order by x.id")
    List<Recall> findAllActiveStops();

    /** 因质量问题、进行中、还没登记过任何报告的召回。 */
    @Query("select x from Recall x where x.qualityIssue = true and x.status = com.cosmetic.scm.domain.CaseStatus.OPEN"
            + " and not exists (select r.id from RecallReport r where r.recallId = x.id) order by x.id")
    List<Recall> findOpenUnreported();

    /** 因质量问题、since 以后关闭、还没登记召回总结报告的召回。 */
    @Query("select x from Recall x where x.qualityIssue = true and x.status = com.cosmetic.scm.domain.CaseStatus.CLOSED and x.closedAt >= :since"
            + " and not exists (select r.id from RecallReport r where r.recallId = x.id and r.kind = com.cosmetic.scm.domain.RecallReportKind.SUMMARY)"
            + " order by x.id")
    List<Recall> findClosedWithoutSummary(@Param("since") java.time.LocalDateTime since);

    /** 期间内发起或期间结束时还没关闭的召回（自查第 24 项）。 */
    @Query("select x from Recall x where x.openedAt < :end and (x.openedAt >= :start or x.closedAt is null or x.closedAt >= :start) order by x.id")
    List<Recall> findRelevant(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end);

    long countByOpenedAtGreaterThanEqualAndOpenedAtLessThan(java.time.LocalDateTime from, java.time.LocalDateTime to);

    long countByStatus(CaseStatus status);
}
