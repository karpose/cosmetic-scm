package com.cosmetic.scm.oemsupervision;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemSupervisionPlanRepository extends JpaRepository<OemSupervisionPlan, Long> {

    List<OemSupervisionPlan> findAllByOrderByPlanYearDescPlannedMonthAscIdDesc();

    List<OemSupervisionPlan> findByPlanYearOrderByPlannedMonthAscIdDesc(int planYear);

    List<OemSupervisionPlan> findByStatusOrderByPlanYearAscPlannedMonthAscIdAsc(String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from OemSupervisionPlan p where p.id = :id")
    Optional<OemSupervisionPlan> lockById(@Param("id") Long id);
}
