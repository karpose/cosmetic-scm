package com.cosmetic.scm.oemportal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.OemReportStatus;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemReportRepository extends JpaRepository<OemReport, Long> {

    List<OemReport> findByMoIdInOrderByIdAsc(Collection<Long> moIds);

    Optional<OemReport> findFirstByMoIdAndStatus(Long moId, OemReportStatus status);

    List<OemReport> findByMoIdInAndStatus(Collection<Long> ids, OemReportStatus status);

    /** 最近一次申报：分批完工的有好几份，以前退回过、后来重报的不算。 */
    Optional<OemReport> findFirstByMoIdOrderByIdDesc(Long moId);

    Optional<OemReport> findFirstByBatchIdAndStatus(Long batchId, OemReportStatus status);

    long countByStatus(OemReportStatus status);

    List<OemReport> findByStatus(OemReportStatus status);

    List<OemReport> findByStatusAndReviewedAtGreaterThanEqualAndReviewedAtLessThan(OemReportStatus status, java.time.LocalDateTime from, java.time.LocalDateTime to);
}
