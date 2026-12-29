package com.cosmetic.scm.production;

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

/** 受托厂绩效周期快照与门户改进通报记录。 */
@Entity
@Table(name = "oem_perf_snapshot")
@Getter
@Setter
@NoArgsConstructor
public class OemPerfSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String periodLabel;

    private LocalDate periodFrom;

    private LocalDate periodTo;

    private Long factoryId;

    private BigDecimal passRatePct;

    private BigDecimal onTimeRatePct;

    private BigDecimal overuseRatePct;

    private Integer score;

    private String grade;

    private boolean publishedToOem;

    private String improvementNote;

    private String publishedBy;

    private LocalDateTime publishedAt;

    private String oemAckNote;

    private String oemAckedBy;

    private LocalDateTime oemAckedAt;

    private String createdBy;

    private LocalDateTime createdAt;
}
