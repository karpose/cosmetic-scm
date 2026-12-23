package com.cosmetic.scm.oemsupervision;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.OemChangeSource;
import com.cosmetic.scm.domain.OemChangeStatus;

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

/** 受托生产企业的一次生产条件、能力变化和评估结论（检查要点委托生产版第 10 项）。 */
@Entity
@Table(name = "oem_change")
@Getter
@Setter
@NoArgsConstructor
public class OemChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String changeNo;

    private Long factoryId;

    /** OemChangeType 名称，逗号隔开。 */
    private String changeTypes;

    @Enumerated(EnumType.STRING)
    private OemChangeSource source;

    private LocalDate foundOn;

    private String description;

    @Enumerated(EnumType.STRING)
    private OemChangeStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String opinion;

    private String ordersPlan;

    private String replacement;

    private Long capaId;

    private String assessedBy;

    private LocalDateTime assessedAt;

    private String resumeNote;

    private String resumedBy;

    private LocalDateTime resumedAt;

    private String cancelReason;

    private String cancelledBy;

    private LocalDateTime cancelledAt;
}
