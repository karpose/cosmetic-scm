package com.cosmetic.scm.complaint;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.CauseRelation;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.domain.Severity;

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

/** 客户 / 消费者投诉。不良反应类投诉须在时限内完成监测上报后才能关闭。 */
@Entity
@Table(name = "complaint")
@Getter
@Setter
@NoArgsConstructor
public class Complaint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String complaintNo;

    private LocalDate receivedDate;

    private String channel;

    private Long customerId;

    private String consumer;

    private Long itemId;

    private Long batchId;

    @Enumerated(EnumType.STRING)
    private ComplaintCategory category;

    @Enumerated(EnumType.STRING)
    private Severity severity;

    private String description;

    @Enumerated(EnumType.STRING)
    private CaseStatus status;

    private String reportNo;

    private LocalDate reportedDate;

    private String conclusion;

    private String capa;

    private Long recallId;

    private String closedBy;

    private LocalDateTime closedAt;

    /** 指定的处理人账号。 */
    private String handler;

    private String investigation;

    private String investigatedBy;

    private LocalDateTime investigatedAt;

    /** 和产品质量的关系，质量部门评价时判断。 */
    @Enumerated(EnumType.STRING)
    private CauseRelation relation;

    private String evaluation;

    private String evaluatedBy;

    private LocalDateTime evaluatedAt;

    /** 发生不良反应者信息。 */
    private String affectedPerson;

    private String symptoms;

    private LocalDate occurredOn;

    private LocalDate usedFrom;

    private LocalDate usedTo;

    /** 医疗机构诊疗情况。 */
    private String medical;

    /** 登记上报时的截止日；之后调整严重程度不影响当时是不是迟报。V72 以前的为空。 */
    private LocalDate reportDue;

    private Long causeCheckId;

    private String createdBy;

    private LocalDateTime createdAt;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;
}
