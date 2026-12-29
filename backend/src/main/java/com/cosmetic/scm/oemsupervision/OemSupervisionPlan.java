package com.cosmetic.scm.oemsupervision;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.SupervisionMethod;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 受托生产年度监督计划（V112）：按年度、受托厂与风险等级编排驻厂/现场/远程/记录调阅计划，并与执行记录关联。 */
@Entity
@Table(name = "oem_supervision_plan")
@Getter
@Setter
@NoArgsConstructor
public class OemSupervisionPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private int planYear;

    private Long factoryId;

    private int plannedMonth;

    @Enumerated(EnumType.STRING)
    private SupervisionMethod method;

    /** HIGH（高风险/儿童眼部等）/ NORMAL / LOW */
    private String riskLevel = "NORMAL";

    /** PLANNED / COMPLETED / CANCELLED */
    private String status;

    private Long supervisionId;

    private String note;

    private String createdBy;

    private LocalDateTime createdAt;
}
