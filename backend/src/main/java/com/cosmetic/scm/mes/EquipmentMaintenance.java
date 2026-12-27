package com.cosmetic.scm.mes;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 设备预防性维护（PM）、故障维修与清洁消毒台账（GMP 第三十二、三十三条）。 */
@Entity
@Table(name = "equipment_maintenance")
@Getter
@Setter
@NoArgsConstructor
public class EquipmentMaintenance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long equipmentId;

    /** PM（预防性维护）/ REPAIR（故障维修）/ CLEAN（清洁消毒） */
    private String kind;

    private LocalDate recordDate;

    private LocalDate nextDue;

    private String content;

    private String result;

    private String performer;

    private String verifiedBy;

    private String createdBy;

    private LocalDateTime createdAt;
}
