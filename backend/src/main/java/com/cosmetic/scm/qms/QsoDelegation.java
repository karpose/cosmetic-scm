package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.DelegationStatus;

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

/** 质量安全负责人授权他人协助履职的一份授权。 */
@Entity
@Table(name = "qso_delegation")
@Getter
@Setter
@NoArgsConstructor
public class QsoDelegation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String delegationNo;

    /** 授权时的质量安全负责人任职。 */
    private Long appointmentId;

    private String delegateUsername;

    /** QsoDuty 代码，逗号分隔。 */
    private String duties;

    /** 具体事项。 */
    private String scope;

    private LocalDate validFrom;

    private LocalDate validTo;

    @Enumerated(EnumType.STRING)
    private DelegationStatus status;

    private String grantedBy;

    private LocalDateTime grantedAt;

    private String revokedBy;

    private LocalDateTime revokedAt;

    private String revokeReason;

    /** 书面同意授权的法定代表人（登记时在任的那位）。V66 以前的授权为空。 */
    private Long legalRepId;

    /** 法定代表人书面同意的日期。 */
    private LocalDate consentOn;

    /** 同意人姓名快照。 */
    private String consentBy;

    /** 补登书面同意的账号（授权时一起登记的为空）。 */
    private String consentRecordedBy;

    /** 被指定人员的资质和履职能力（主体责任规定第十四条）。 */
    private String delegateQualification;
}
