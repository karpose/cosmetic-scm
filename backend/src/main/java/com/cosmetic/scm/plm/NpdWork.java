package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "npd_work")
@Getter
@Setter
public class NpdWork {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long projectId;
    public enum Kind { TASK, MILESTONE, SAMPLE, SPEC, BUDGET, COST }
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private String title;
    private String ownerName;
    private LocalDate startOn;
    private LocalDate dueOn;
    private Long trialId;
    private Long specProjectId;
    private BigDecimal amount;
    private String state;
    private String createdBy;
    private LocalDateTime createdAt;
    private String decisionNote;
    private String decidedBy;
    private LocalDateTime decidedAt;
}
