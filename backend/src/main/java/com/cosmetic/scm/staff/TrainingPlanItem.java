package com.cosmetic.scm.staff;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.cosmetic.scm.domain.TrainingCategory;
import com.cosmetic.scm.domain.TrainingKind;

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

/** 培训计划里的一项。 */
@Entity
@Table(name = "training_plan_item")
@Getter
@Setter
@NoArgsConstructor
public class TrainingPlanItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long planId;

    @Enumerated(EnumType.STRING)
    private TrainingKind kind;

    @Enumerated(EnumType.STRING)
    private TrainingCategory category;

    private String topic;

    /** 培训对象。 */
    private String audience;

    /** 年度培训的计划完成日期，入职培训为空。 */
    private LocalDate dueOn;

    private BigDecimal hours;
}
