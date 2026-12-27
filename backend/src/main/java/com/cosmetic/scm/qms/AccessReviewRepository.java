package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccessReviewRepository extends JpaRepository<AccessReview, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AccessReview r where r.id = :id")
    Optional<AccessReview> lockById(@Param("id") Long id);

    List<AccessReview> findTop300ByOrderByRecordDateDescIdDesc();

    List<AccessReview> findAllByOrderByRecordDateDescIdDesc();

    List<AccessReview> findByRecordDateBetweenOrderByRecordDateDescIdDesc(LocalDate from, LocalDate to);

    @Query("select max(r.recordDate) from AccessReview r where r.voidedAt is null and r.recordDate <= :day")
    LocalDate latestReview(@Param("day") LocalDate day);
}
