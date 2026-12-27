package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BackupDrillRepository extends JpaRepository<BackupDrill, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from BackupDrill r where r.id = :id")
    Optional<BackupDrill> lockById(@Param("id") Long id);

    List<BackupDrill> findTop300ByOrderByRecordDateDescIdDesc();

    List<BackupDrill> findAllByOrderByRecordDateDescIdDesc();

    List<BackupDrill> findByRecordDateBetweenOrderByRecordDateDescIdDesc(LocalDate from, LocalDate to);

    @Query("select max(r.recordDate) from BackupDrill r where r.voidedAt is null and r.successful = true and r.recordDate <= :day")
    LocalDate latestSuccess(@Param("day") LocalDate day);

    Optional<BackupDrill> findFirstByVoidedAtIsNullAndRecordDateLessThanEqualOrderByRecordDateDescIdDesc(LocalDate day);
}
