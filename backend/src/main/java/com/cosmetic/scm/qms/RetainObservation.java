package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.RetainObservationResult;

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

/** 一次留样观察（检查要点委托生产版第 16 项）。只增不改，录错的作废（保留）。 */
@Entity
@Table(name = "retain_observation")
@Getter
@Setter
@NoArgsConstructor
public class RetainObservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long sampleId;

    private Long batchId;

    private LocalDate observedOn;

    @Enumerated(EnumType.STRING)
    private RetainObservationResult result;

    /** 看了哪些方面，RetainCheck 名称逗号隔开。 */
    private String checks;

    private String note;

    private LocalDate expDate;

    private boolean withinShelfLife;

    private Long deviationId;

    private String dupKey;

    private boolean voided;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String createdBy;

    private LocalDateTime createdAt;
}
