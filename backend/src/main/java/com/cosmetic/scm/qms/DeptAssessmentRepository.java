package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeptAssessmentRepository extends JpaRepository<DeptAssessment, Long> {

    List<DeptAssessment> findTop300ByOrderByAssessedOnDescIdDesc();

    List<DeptAssessment> findAllByOrderByAssessedOnDescIdDesc();

    List<DeptAssessment> findByAssessedOnBetweenOrderByAssessedOnDescIdDesc(LocalDate from, LocalDate to);

    boolean existsByPeriodFromAndPeriodToAndVoidedAtIsNull(LocalDate periodFrom, LocalDate periodTo);

    Optional<DeptAssessment> findFirstByVoidedAtIsNullAndAssessedOnLessThanEqualOrderByAssessedOnDescIdDesc(LocalDate day);

    /** 有效、还没有签收的。 */
    List<DeptAssessment> findByVoidedAtIsNullAndReceivedOnIsNullAndAssessedOnLessThanEqualOrderById(LocalDate day);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from DeptAssessment x where x.id = :id")
    Optional<DeptAssessment> lockById(@Param("id") Long id);
}
