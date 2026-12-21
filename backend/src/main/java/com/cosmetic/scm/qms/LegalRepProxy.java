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

/**
 * 法定代表人委托的代为履行化妆品质量安全全面管理工作的被委托人（主体责任规定第六条），按授权委托书登记职责和权限。
 * 同一时间只有一位生效的被委托人；法定代表人卸任时一并撤销。
 */
@Entity
@Table(name = "legal_rep_proxy")
@Getter
@Setter
@NoArgsConstructor
public class LegalRepProxy {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String proxyNo;

    private Long legalRepId;

    private String personName;

    private String username;

    private String jobTitle;

    private String duties;

    private String powers;

    private LocalDate signedOn;

    private LocalDate validFrom;

    /** 空表示长期。 */
    private LocalDate validTo;

    @Enumerated(EnumType.STRING)
    private DelegationStatus status;

    private String openKey;

    private String createdBy;

    private LocalDateTime createdAt;

    private String revokedBy;

    private LocalDateTime revokedAt;

    private String revokeReason;
}
