package com.cosmetic.scm.mes;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchRecordStepEquipmentRepository extends JpaRepository<BatchRecordStepEquipment, Long> {

    List<BatchRecordStepEquipment> findByStepIdInOrderByIdAsc(Collection<Long> stepIds);

    List<BatchRecordStepEquipment> findByEquipmentId(Long equipmentId);
}
