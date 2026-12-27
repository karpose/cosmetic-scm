package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 实验室 100% 分相研发配方（Lab Formula），支持多轮次小试打样迭代与一键转正式配方草稿。 */
@Entity
@Table(name = "lab_formula")
@Getter
@Setter
@NoArgsConstructor
public class LabFormula {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_LOCKED = "LOCKED";
    public static final String STATUS_PROMOTED = "PROMOTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long projectId;

    private String formulaCode;

    private int roundNo;

    private String title;

    @Column(name = "target_net_g")
    private BigDecimal targetNetG;

    private String processParams;

    private String status;

    private Long promotedVersionId;

    private String createdBy;

    private LocalDateTime createdAt;
}
