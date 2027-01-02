package com.cosmetic.scm.planning;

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

/** 计划快照：冻结某一时刻的成品补货建议与人工计划量，用于后续计划达成率追踪与审计留痕。 */
@Entity
@Table(name = "plan_snapshot")
@Getter
@Setter
@NoArgsConstructor
public class PlanSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String snapshotNo;

    private String title;

    private String paramsJson;

    private int fgCount;

    private int belowRopCount;

    private BigDecimal totalSuggested = BigDecimal.ZERO;

    private String note;

    private String createdBy;

    private LocalDateTime createdAt;

    /** 冻结时已存在的最大生产单 ID。旧快照未记录此值。 */
    private Long lastOrderId;
}
