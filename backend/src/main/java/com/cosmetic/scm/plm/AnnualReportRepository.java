package com.cosmetic.scm.plm;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.AnnualReportStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AnnualReportRepository extends JpaRepository<AnnualReport, Long> {

    List<AnnualReport> findTop300ByOrderByIdDesc();

    List<AnnualReport> findAllByOrderByIdDesc();

    List<AnnualReport> findByReportYearAndStatus(Integer reportYear, AnnualReportStatus status);

    List<AnnualReport> findByStatusOrderById(AnnualReportStatus status);

    boolean existsByFgItemIdAndReportYearAndStatusIn(Long fgItemId, Integer reportYear, Collection<AnnualReportStatus> statuses);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from AnnualReport x where x.id = :id")
    Optional<AnnualReport> lockById(@Param("id") Long id);
}
