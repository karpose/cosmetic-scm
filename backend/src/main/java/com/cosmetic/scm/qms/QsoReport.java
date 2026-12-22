package com.cosmetic.scm.qms;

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

/** 质量安全负责人给法定代表人的一份书面报告。提交后内容不能改，只能签收或作废。 */
@Entity
@Table(name = "qso_report")
@Getter
@Setter
@NoArgsConstructor
public class QsoReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String reportNo;

    /** 报告人的任职。 */
    private Long appointmentId;

    /** 报告人姓名快照。 */
    private String qsoName;

    private LocalDate periodFrom;

    private LocalDate periodTo;

    private LocalDate reportOn;

    /** 提交时系统按报告期统计的数字，一行一条。 */
    private String systemFacts;

    private String operation;

    private String problems;

    private String deptAssessment;

    private String suggestions;

    private String submittedBy;

    private LocalDateTime submittedAt;

    private LocalDate receivedOn;

    /** 签收人身份：法定代表人、主要负责人、被委托人。 */
    private String receiverTitle;

    private String receiverName;

    private String receiverOpinion;

    /** true 本人在系统里签收，false 按签字的纸质报告登记。 */
    private Boolean receiptOnline;

    private String receivedBy;

    private LocalDateTime receivedAt;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;
}
