package com.cosmetic.scm.staff;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.TrainingPlanStatus;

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

/** 一年的培训计划（入职培训和年度培训），一年一份，批准后要改先转为调整。 */
@Entity
@Table(name = "training_plan")
@Getter
@Setter
@NoArgsConstructor
public class TrainingPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private int planYear;

    /** 每调整一次加 1。 */
    private int versionNo;

    @Enumerated(EnumType.STRING)
    private TrainingPlanStatus status;

    /** 最近一次的退回意见或调整原因。 */
    private String note;

    private String createdBy;

    private LocalDateTime createdAt;

    private String submittedBy;

    private LocalDateTime submittedAt;

    private String approvedBy;

    private LocalDateTime approvedAt;
}
