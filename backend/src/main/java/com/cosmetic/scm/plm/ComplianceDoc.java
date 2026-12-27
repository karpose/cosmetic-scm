package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.ComplianceDocStatus;
import com.cosmetic.scm.domain.ComplianceDocType;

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

/** 产品的一份合规资料（安全评估、检验报告、功效宣称依据、标签），对应某个配方版本。报告文件作为附件。 */
@Entity
@Table(name = "compliance_doc")
@Getter
@Setter
@NoArgsConstructor
public class ComplianceDoc {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String docNo;

    private Long fgItemId;

    private Long formulaVersionId;

    @Enumerated(EnumType.STRING)
    private ComplianceDocType docType;

    private String title;

    /** 功效宣称的内容，如“保湿”。 */
    private String claim;

    /** 评估人或出具机构。 */
    private String evaluator;

    private LocalDate docDate;

    private String note;

    /** 检验报告：受检样品的生产企业和批号。 */
    private Long factoryId;

    private String sampleLot;

    /** 共用配方体系近似产品的报告：代表产品的那份资料，和近似、等效的说明。 */
    private Long sharedFromId;

    private String shareNote;

    /** 功效宣称依据的摘要什么时候公布、在哪里。 */
    private LocalDate summaryDate;

    private String summaryRef;

    private String summaryBy;

    @Enumerated(EnumType.STRING)
    private ComplianceDocStatus status;

    private String rejectNote;

    private String voidReason;

    private String signedBy;

    private LocalDateTime signedAt;

    private String createdBy;

    private LocalDateTime createdAt;

    /** 关联的安全评估人员资质档案 ID（V108）。 */
    private Long assessorId;

    /** 安全评估版本：FULL 完整版 / SIMPLIFIED 简化版（V108）。 */
    private String safetyVersion;

    /** 防腐挑战试验状态：PASS 已通过 / WAIVED 免于评价 / PENDING 待完成（V108）。 */
    private String preservativeStatus;

    private String preservativeBasis;

    /** 包材相容性试验状态：PASS 已通过 / WAIVED 免于评价 / PENDING 待完成（V108）。 */
    private String compatibilityStatus;

    private String compatibilityBasis;
}
