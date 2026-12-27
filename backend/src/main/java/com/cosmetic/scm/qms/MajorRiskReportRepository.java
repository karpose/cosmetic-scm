package com.cosmetic.scm.qms;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MajorRiskReportRepository extends JpaRepository<MajorRiskReport, Long> {

    List<MajorRiskReport> findAllByOrderByIdDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from MajorRiskReport x where x.id = :id")
    Optional<MajorRiskReport> lockById(@Param("id") Long id);
}
