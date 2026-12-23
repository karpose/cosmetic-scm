package com.cosmetic.scm.staff;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TrainingPlanRepository extends JpaRepository<TrainingPlan, Long> {

    List<TrainingPlan> findAllByOrderByPlanYearDesc();

    Optional<TrainingPlan> findByPlanYear(int planYear);

    List<TrainingPlan> findByStatusOrderByPlanYear(com.cosmetic.scm.domain.TrainingPlanStatus status);

    boolean existsByPlanYear(int planYear);

    /** 只查 id：之后加锁读取才能拿到最新状态。 */
    @Query("select i.planId from TrainingPlanItem i where i.id = :itemId")
    Optional<Long> findIdByItemId(@Param("itemId") Long itemId);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from TrainingPlan x where x.id = :id")
    Optional<TrainingPlan> lockById(@Param("id") Long id);
}
