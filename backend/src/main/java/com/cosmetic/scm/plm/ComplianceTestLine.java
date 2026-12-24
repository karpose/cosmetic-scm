package com.cosmetic.scm.plm;

import java.time.LocalDate;

import com.cosmetic.scm.domain.LabKind;
import com.cosmetic.scm.domain.TestCategory;
import com.cosmetic.scm.domain.TestOutcome;
import com.cosmetic.scm.domain.WaiverBasis;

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

/** 检验报告资料里的一类检验：合格、不合格或免于提交。 */
@Entity
@Table(name = "compliance_test_line")
@Getter
@Setter
@NoArgsConstructor
public class ComplianceTestLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long docId;

    @Enumerated(EnumType.STRING)
    private TestCategory category;

    @Enumerated(EnumType.STRING)
    private TestOutcome outcome;

    @Enumerated(EnumType.STRING)
    private LabKind labKind;

    private String labName;

    private String reportNo;

    private LocalDate reportDate;

    @Enumerated(EnumType.STRING)
    private WaiverBasis waiverBasis;

    private String content;
}
