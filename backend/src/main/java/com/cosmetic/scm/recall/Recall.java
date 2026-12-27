package com.cosmetic.scm.recall;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.CaseStatus;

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

/** 产品召回。由质量安全负责人发起和关闭，发起时冻结批次并按出库记录生成客户通知。 */
@Entity
@Table(name = "recall")
@Getter
@Setter
@NoArgsConstructor
public class Recall {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String recallNo;

    private Long batchId;

    private Long complaintId;

    private String reason;

    @Enumerated(EnumType.STRING)
    private CaseStatus status;

    private BigDecimal shippedQty;

    private String conclusion;

    private String openedByName;

    private LocalDateTime openedAt;

    private String closedByName;

    private LocalDateTime closedAt;

    /** 批次的成品，停止生产按它判断（V64）。 */
    private Long itemId;

    /** 是否因产品质量问题召回：是的要向所在地省级药品监督管理部门报告召回和处理情况（V64 以前的都按是）。 */
    private boolean qualityIssue = true;

    /** 发起时选择停止生产：召回进行中、没有解除时，同一成品不能新建生产单、发料和补料。 */
    private boolean stopProduction;

    private LocalDateTime stopLiftedAt;

    private String stopLiftedBy;

    private String stopLiftReason;

    /** 召回分级：LEVEL_1（一级，1日）/ LEVEL_2（二级，3日）/ LEVEL_3（三级，7日）。 */
    private String recallLevel;

    /** 多批次召回时额外冻结并纳入召回的批号（逗号分隔）。 */
    private String extraBatchNos;

    /** 按召回分级计算的法定监管报告截止日。 */
    private java.time.LocalDate reportDeadline;

    /** 停产正在生效：召回进行中、选了停止生产、没有解除。 */
    public boolean stopActive() {
        return status == CaseStatus.OPEN && stopProduction && stopLiftedAt == null;
    }
}
