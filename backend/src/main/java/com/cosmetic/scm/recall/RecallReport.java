package com.cosmetic.scm.recall;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.RecallReportKind;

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

/** 召回向监管部门的报告登记（GMP 第六十三条第三款，V64）。只增不改。 */
@Entity
@Table(name = "recall_report")
@Getter
@Setter
@NoArgsConstructor
public class RecallReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long recallId;

    @Enumerated(EnumType.STRING)
    private RecallReportKind kind;

    private LocalDate reportDate;

    private String authority;

    private String reportRef;

    private String note;

    private String createdBy;

    private LocalDateTime createdAt;
}
