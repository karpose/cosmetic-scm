package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface QsoReportRepository extends JpaRepository<QsoReport, Long> {

    List<QsoReport> findTop300ByOrderByReportOnDescIdDesc();

    List<QsoReport> findAllByOrderByReportOnDescIdDesc();

    List<QsoReport> findByReportOnBetweenOrderByReportOnDescIdDesc(LocalDate from, LocalDate to);

    boolean existsByPeriodFromAndPeriodToAndVoidedAtIsNull(LocalDate periodFrom, LocalDate periodTo);

    Optional<QsoReport> findFirstByVoidedAtIsNullAndReportOnLessThanEqualOrderByReportOnDescIdDesc(LocalDate day);

    /** 有效、还没有签收的报告。 */
    List<QsoReport> findByVoidedAtIsNullAndReceivedOnIsNullAndReportOnLessThanEqualOrderById(LocalDate day);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from QsoReport x where x.id = :id")
    Optional<QsoReport> lockById(@Param("id") Long id);
}
