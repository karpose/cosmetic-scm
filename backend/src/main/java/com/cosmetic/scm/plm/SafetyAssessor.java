package com.cosmetic.scm.plm;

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

/** 化妆品安全评估人员资质档案（《化妆品安全评估技术导则》要求具备 5 年以上相关专业从业经历）。 */
@Entity
@Table(name = "safety_assessor")
@Getter
@Setter
@NoArgsConstructor
public class SafetyAssessor {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private String qualification;

    private int experienceYears;

    private String certNo;

    private LocalDate validUntil;

    private boolean active = true;

    private String note;

    private String createdBy;

    private LocalDateTime createdAt;
}
