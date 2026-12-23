package com.cosmetic.scm.qms;

import com.cosmetic.scm.domain.DeptDutyResult;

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

/** 一个部门的评估结果。部门名称、负责人和职责是评估时的快照。 */
@Entity
@Table(name = "dept_assessment_line")
@Getter
@Setter
@NoArgsConstructor
public class DeptAssessmentLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long assessmentId;

    private Long departmentId;

    private String deptName;

    private String headName;

    private String duties;

    @Enumerated(EnumType.STRING)
    private DeptDutyResult result;

    private String risks;

    private String measures;
}
