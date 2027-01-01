package com.cosmetic.scm.mes;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.StepStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchRecordStepRepository extends JpaRepository<BatchRecordStep, Long> {

    List<BatchRecordStep> findByMoIdOrderByStepNo(Long moId);

    List<BatchRecordStep> findByMoIdInOrderByMoIdAscStepNoAsc(Collection<Long> moIds);

    List<BatchRecordStep> findByEquipmentId(Long equipmentId);

    Optional<BatchRecordStep> findByMoIdAndStepNo(Long moId, Integer stepNo);

    List<BatchRecordStep> findByCriticalTrueAndStatusOrderByIdAsc(StepStatus status);

    List<BatchRecordStep> findByIpcPassFalseOrderByIdDesc();
}
