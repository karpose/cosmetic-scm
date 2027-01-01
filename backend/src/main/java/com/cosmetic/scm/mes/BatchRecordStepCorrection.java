package com.cosmetic.scm.mes;

import java.math.BigDecimal;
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
 * 批记录工序受控更正（GMP 划改留痕）：
 * 工序执行后发现录入笔误或漏记的，不能直接覆盖，需提交更正申请（原值/新值/原因），由质量部门（QA/QSO，不能是申请人）签批生效。
 */
@Entity
@Table(name = "batch_record_step_correction")
@Getter
@Setter
@NoArgsConstructor
public class BatchRecordStepCorrection {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    private Long stepId;

    private Integer stepNo;

    /** IPC_VALUE / NOTE / IPC_ITEM */
    private String fieldName;

    private String fieldLabel;

    private String oldValue;

    private String newValue;

    private BigDecimal newIpcValue;

    private Boolean newIpcPass;

    private Long ipcItemId;

    private String reason;

    /** PENDING / APPROVED / REJECTED */
    private String status;

    private String requestedBy;

    private LocalDateTime requestedAt;

    private String decidedBy;

    private LocalDateTime decidedAt;

    private String decideNote;
}
