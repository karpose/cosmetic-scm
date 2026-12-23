package com.cosmetic.scm.plm;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.ConsistencyKind;
import com.cosmetic.scm.domain.ConsistencyStatus;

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

/** 一个成品在一家生产方的一次生产一致性审核。有结论后不能改，要改重新审核。 */
@Entity
@Table(name = "consistency_review")
@Getter
@Setter
@NoArgsConstructor
public class ConsistencyReview {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String reviewNo;

    @Enumerated(EnumType.STRING)
    private ConsistencyKind kind;

    private Long fgItemId;

    private Long factoryId;

    private Long filingId;

    private String filingNo;

    private Long formulaVersionId;

    private String artworkIds;

    private String factoryName;

    private String factoryAddress;

    private String factoryLicense;

    private String processBasis;

    private String note;

    @Enumerated(EnumType.STRING)
    private ConsistencyStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String conclusion;

    private String measures;

    private Long deviationId;

    private String reviewedBy;

    private LocalDateTime reviewedAt;

    private String withdrawReason;

    private String withdrawnBy;

    private LocalDateTime withdrawnAt;

    private String openKey;
}
