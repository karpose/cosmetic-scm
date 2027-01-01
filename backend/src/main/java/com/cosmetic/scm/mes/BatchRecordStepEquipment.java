package com.cosmetic.scm.mes;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 批记录工序关联的多台生产设备。 */
@Entity
@Table(name = "batch_record_step_equipment")
@Getter
@Setter
@NoArgsConstructor
public class BatchRecordStepEquipment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long stepId;

    private Long equipmentId;
}
