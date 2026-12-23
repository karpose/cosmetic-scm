package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.CauseCheckStatus;
import com.cosmetic.scm.domain.CauseCheckTrigger;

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

/** 有因启动自查（主体责任规定第十九条、《化妆品不良反应监测管理办法》第二十六条）。 */
@Entity
@Table(name = "cause_check")
@Getter
@Setter
@NoArgsConstructor
public class CauseCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String checkNo;

    @Enumerated(EnumType.STRING)
    private CauseCheckTrigger cause;

    /** 获知日期。 */
    private LocalDate happenedOn;

    private String causeRef;

    private String reason;

    private Long itemId;

    private Long batchId;

    /** 已采取的风险控制措施。 */
    private String controls;

    private String plan;

    /** 查过的方面（CauseCheckAspect），逗号分隔。 */
    private String aspects;

    private String problems;

    private String assessment;

    private String measures;

    @Enumerated(EnumType.STRING)
    private CauseCheckStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String submittedBy;

    private LocalDateTime submittedAt;

    private String rejectNote;

    private String approvedBy;

    private LocalDateTime approvedAt;

    /** 报告法定代表人的日期。 */
    private LocalDate repReportedOn;

    private String repName;

    private String feedback;

    private String repRecordedBy;

    /** 报送监测机构和药监部门的日期。 */
    private LocalDate authorityOn;

    private String authority;

    private String authorityRef;

    private String authorityBy;

    /** 整改完成后对质量管理体系的评估。 */
    private String systemAssessment;

    private String closedBy;

    private LocalDateTime closedAt;

    private String cancelReason;

    private String cancelledBy;

    private LocalDateTime cancelledAt;
}
