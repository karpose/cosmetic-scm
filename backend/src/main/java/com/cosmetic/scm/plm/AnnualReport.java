package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;
import com.cosmetic.scm.domain.AnnualReportStatus;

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

/** 普通化妆品年度报告：每个成品每个提交年度一份，质量安全负责人审核通过才能登记提交。 */
@Entity
@Table(name = "annual_report")
@Getter
@Setter
@NoArgsConstructor
public class AnnualReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long fgItemId;

    private Integer reportYear;

    private String filingNo;

    private String production;

    private String compliance;

    @Enumerated(EnumType.STRING)
    private AnnualReportStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String preparedBy;

    private String reviewedBy;

    private LocalDateTime reviewedAt;

    private LocalDate submittedDate;

    private String receiptNo;

    private String submittedBy;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String dupKey;
}
