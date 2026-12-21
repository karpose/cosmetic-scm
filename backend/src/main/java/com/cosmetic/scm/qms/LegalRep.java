package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.AppointmentStatus;
import com.cosmetic.scm.domain.LegalRepTitle;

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

/** 法定代表人（或者主要负责人）的在任登记。只记 ACTIVE / ENDED 两种状态，换人时前任自动卸任。 */
@Entity
@Table(name = "legal_rep")
@Getter
@Setter
@NoArgsConstructor
public class LegalRep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String repNo;

    @Enumerated(EnumType.STRING)
    private LegalRepTitle title;

    private String personName;

    /** 对应的系统账号，可空（法定代表人不一定用系统）。 */
    private String username;

    private LocalDate appointedOn;

    private String note;

    @Enumerated(EnumType.STRING)
    private AppointmentStatus status;

    private String openKey;

    private LocalDate endedOn;

    private String endReason;

    private String createdBy;

    private LocalDateTime createdAt;

    private String endedBy;
}
