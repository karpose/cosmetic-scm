package com.cosmetic.scm.plm;

import com.cosmetic.scm.domain.EfficacyClaim;
import com.cosmetic.scm.domain.LabKind;
import com.cosmetic.scm.domain.MethodSource;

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

/** 功效宣称依据资料里的一项宣称：用什么方式评价、谁做的、结果。methods 是逗号分隔的 EvalMethod。 */
@Entity
@Table(name = "compliance_claim_line")
@Getter
@Setter
@NoArgsConstructor
public class ComplianceClaimLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long docId;

    @Enumerated(EnumType.STRING)
    private EfficacyClaim claim;

    private String methods;

    @Enumerated(EnumType.STRING)
    private LabKind labKind;

    private String labName;

    @Enumerated(EnumType.STRING)
    private MethodSource methodSource;

    private String reportNo;

    private String result;
}
