package com.cosmetic.scm.qms;

import java.math.BigDecimal;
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

/** 企业对质量安全负责人的一次考核评估（主体责任规定第二十一条）。登记后不能改，只能作废。 */
@Entity
@Table(name = "qso_evaluation")
@Getter
@Setter
@NoArgsConstructor
public class QsoEvaluation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String evalNo;

    private Long appointmentId;

    private String qsoName;

    private LocalDate evaluatedOn;

    private String evaluator;

    /** 履职能力。 */
    private String ability;

    /** 履行职责情况。 */
    private String performance;

    /** 登记时考核当年的累计学时。 */
    private BigDecimal trainingHours;

    private boolean qualified;

    /** 不符合要求时法定代表人采取的措施。 */
    private String measures;

    private String createdBy;

    private LocalDateTime createdAt;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;
}
