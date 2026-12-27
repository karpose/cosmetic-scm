package com.cosmetic.scm.quality;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 实验室超标结果（OOS）调查记录（GMP 检验室管理）。
 * 先开展 Phase I 实验室调查（判断是否检验误差、制定复检方案并审批），无实验室误差时升级 Phase II 生产与物料原因调查并关联偏差。
 */
@Entity
@Table(name = "oos_investigation")
@Getter
@Setter
@NoArgsConstructor
public class OosInvestigation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String oosNo;

    private Long inspectionId;

    private Long batchId;

    private Long itemId;

    /** PHASE_I / PHASE_II */
    private String phase;

    /** OPEN / RETEST_APPROVED / CLOSED */
    private String status;

    private Boolean labErrorFound;

    private String labRootCause;

    private String retestPlan;

    private String retestApprovedBy;

    private LocalDateTime retestApprovedAt;

    private String retestResult;

    @jakarta.persistence.Column(name = "phase2_cause")
    private String phase2Cause;

    private Long deviationId;

    private String conclusion;

    private String closedBy;

    private LocalDateTime closedAt;

    private String createdBy;

    private LocalDateTime createdAt;
}
