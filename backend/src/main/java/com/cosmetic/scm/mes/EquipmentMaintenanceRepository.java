package com.cosmetic.scm.mes;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EquipmentMaintenanceRepository extends JpaRepository<EquipmentMaintenance, Long> {

    List<EquipmentMaintenance> findByEquipmentIdOrderByRecordDateDescIdDesc(Long equipmentId);

    List<EquipmentMaintenance> findByEquipmentIdInOrderByRecordDateDescIdDesc(Collection<Long> equipmentIds);

    List<EquipmentMaintenance> findAllByOrderByRecordDateDescIdDesc();
}
