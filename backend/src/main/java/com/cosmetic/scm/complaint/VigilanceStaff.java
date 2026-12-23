package com.cosmetic.scm.complaint;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.VigilanceDuty;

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

/** 指定的投诉处理人或不良反应监测人员（GMP 第六十一、六十二条）。只增不改，卸任写日期和原因。 */
@Entity
@Table(name = "vigilance_staff")
@Getter
@Setter
@NoArgsConstructor
public class VigilanceStaff {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    private VigilanceDuty duty;

    private String username;

    private String personName;

    /** 具备的知识和培训情况。 */
    private String qualification;

    private LocalDate startedOn;

    private String createdBy;

    private LocalDateTime createdAt;

    private LocalDate endedOn;

    private String endReason;

    private String endedBy;

    private LocalDateTime endedAt;

    /** 职责/账号，卸任后置空，唯一约束保证同一人同一职责只有一条在任。 */
    private String openKey;
}
