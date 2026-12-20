package com.cosmetic.scm.batchfix;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "batch_correction")
@Getter
@Setter
public class BatchCorrection {
    public enum Status {
        PENDING("待审批"), CORRECTED("已更正"), REJECTED("已退回"), WITHDRAWN("已撤回");

        @Getter private final String label;

        Status(String label) {
            this.label = label;
        }
    }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(updatable = false)
    private String correctionNo;
    @Column(updatable = false)
    private Long batchId;
    @Column(updatable = false)
    private String oldExtBatchNo;
    @Column(updatable = false)
    private String newExtBatchNo;
    @Column(updatable = false)
    private LocalDate oldMfgDate;
    @Column(updatable = false)
    private LocalDate newMfgDate;
    @Column(updatable = false)
    private LocalDate oldExpDate;
    @Column(updatable = false)
    private LocalDate newExpDate;
    @Column(updatable = false)
    private String reason;
    @Enumerated(EnumType.STRING)
    private Status status;
    @Column(updatable = false)
    private String requestedBy;
    @Column(updatable = false)
    private LocalDateTime requestedAt;
    private String decidedBy;
    private LocalDateTime decidedAt;
    private String decisionNote;
    @JsonIgnore
    private Long openKey;
}
