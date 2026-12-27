package com.cosmetic.scm.qms;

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
 * 重大质量安全风险即时报告（《企业落实化妆品质量安全主体责任监督管理规定》第十一、十三条）。
 * 发现重大质量安全风险时立即向法定代表人报告并提出停止生产经营等建议，记录法定代表人决策意见与闭环留痕。
 */
@Entity
@Table(name = "major_risk_report")
@Getter
@Setter
@NoArgsConstructor
public class MajorRiskReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String reportNo;

    /** DEVIATION / ADVERSE / RECALL / INSPECTION / OTHER */
    private String riskSource;

    private String sourceNo;

    private Long batchId;

    private String title;

    private String riskSummary;

    private String suggestedAction;

    private boolean stopSuggested;

    /** REPORTED / DECIDED / CLOSED */
    private String status;

    private String reportedBy;

    private LocalDateTime reportedAt;

    private String decisionBy;

    private String decisionTitle;

    private String decisionOpinion;

    private Boolean stopApproved;

    private LocalDateTime decidedAt;

    private String closedBy;

    private LocalDateTime closedAt;
}
