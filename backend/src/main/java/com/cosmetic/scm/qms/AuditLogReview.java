package com.cosmetic.scm.qms;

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

/** 电子记录审计日志定期审阅记录（GMP 第五十七条电子记录管理）。 */
@Entity
@Table(name = "audit_log_review")
@Getter
@Setter
@NoArgsConstructor
public class AuditLogReview {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private LocalDate reviewDate;

    private LocalDate periodFrom;

    private LocalDate periodTo;

    private boolean abnormalFound;

    private String findings;

    private String resolution;

    private String reviewer;

    private LocalDateTime createdAt;
}
