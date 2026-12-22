package com.cosmetic.scm.staff;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.TrainingCategory;
import com.cosmetic.scm.domain.TrainingKind;
import com.cosmetic.scm.domain.TrainingMethod;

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

/** 一次培训。登记后不能改，只能作废重登。 */
@Entity
@Table(name = "training_session")
@Getter
@Setter
@NoArgsConstructor
public class TrainingSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String sessionNo;

    private Long planItemId;

    @Enumerated(EnumType.STRING)
    private TrainingKind kind;

    @Enumerated(EnumType.STRING)
    private TrainingCategory category;

    private String topic;

    private String content;

    @Enumerated(EnumType.STRING)
    private TrainingMethod method;

    private LocalDate trainedOn;

    private BigDecimal hours;

    private String trainer;

    private String assessMethod;

    /** 入职、调岗培训对应的岗位。 */
    private String targetPost;

    private String createdBy;

    private LocalDateTime createdAt;

    private String voidReason;

    private String voidedBy;

    private LocalDateTime voidedAt;
}
