package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface QsoEvaluationRepository extends JpaRepository<QsoEvaluation, Long> {

    List<QsoEvaluation> findTop300ByOrderByEvaluatedOnDescIdDesc();

    List<QsoEvaluation> findAllByOrderByEvaluatedOnDescIdDesc();

    List<QsoEvaluation> findByEvaluatedOnBetweenOrderByEvaluatedOnDescIdDesc(LocalDate from, LocalDate to);

    boolean existsByAppointmentIdAndEvaluatedOnAndVoidedAtIsNull(Long appointmentId, LocalDate evaluatedOn);

    /** 这份任职截至那天最近一次有效的考核评估。 */
    Optional<QsoEvaluation> findFirstByAppointmentIdAndVoidedAtIsNullAndEvaluatedOnLessThanEqualOrderByEvaluatedOnDescIdDesc(Long appointmentId, LocalDate day);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from QsoEvaluation x where x.id = :id")
    Optional<QsoEvaluation> lockById(@Param("id") Long id);
}
