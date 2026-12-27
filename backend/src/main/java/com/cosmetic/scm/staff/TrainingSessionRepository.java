package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TrainingSessionRepository extends JpaRepository<TrainingSession, Long> {

    List<TrainingSession> findTop300ByOrderByTrainedOnDescIdDesc();

    List<TrainingSession> findAllByOrderByTrainedOnDescIdDesc();

    List<TrainingSession> findByTrainedOnBetweenOrderByTrainedOnDescIdDesc(LocalDate from, LocalDate to);

    /** 引用这一项的培训，含已作废的。 */
    boolean existsByPlanItemId(Long planItemId);

    /** 截至那天已有有效培训的计划项。 */
    @Query("select distinct s.planItemId from TrainingSession s where s.planItemId in :itemIds and s.voidedAt is null and s.trainedOn <= :day")
    List<Long> findDoneItemIds(@Param("itemIds") Collection<Long> itemIds, @Param("day") LocalDate day);

    /** 只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from TrainingSession x where x.id = :id")
    Optional<TrainingSession> lockById(@Param("id") Long id);
}
