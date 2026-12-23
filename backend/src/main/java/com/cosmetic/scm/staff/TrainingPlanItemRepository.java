package com.cosmetic.scm.staff;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TrainingPlanItemRepository extends JpaRepository<TrainingPlanItem, Long> {

    List<TrainingPlanItem> findByPlanIdInOrderById(Collection<Long> planIds);

    Optional<TrainingPlanItem> findByIdAndPlanId(Long id, Long planId);
}
