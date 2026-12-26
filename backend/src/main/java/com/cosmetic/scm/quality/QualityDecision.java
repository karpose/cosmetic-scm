package com.cosmetic.scm.quality;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.QcStage;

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

/** 质量签批记录：物料检验放行、成品上市放行。只新增，不修改。 */
@Entity
@Table(name = "quality_decision")
@Getter
@Setter
@NoArgsConstructor
public class QualityDecision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long batchId;

    @Enumerated(EnumType.STRING)
    private QcStage stage;

    @Enumerated(EnumType.STRING)
    private Decision decision;

    private String reportNo;

    private String note;

    private String checklist;

    private Integer retainQty;

    private Long retainWarehouseId;

    private String retainLocation;

    private LocalDate retainUntil;

    private Long signedById;

    private String signedByName;

    private LocalDateTime signedAt;

    /** 上市放行时受托厂负责人审核的核对结果（OemQsoRule.Status 的名称）。自产、期初和 V60 以前的放行为空。 */
    private String oemQsoStatus;

    /** 上市放行时标签标注生产企业的核对结果（LabelMakerRule.Status 的名称）。期初批次和 V71 以前的放行为空。 */
    private String labelStatus;

    /** 核对没通过时，质量安全负责人写的人工核对说明。 */
    private String labelNote;

    /** 上市放行时出厂检验项目的核对结果（FactoryTestRule.Status 的名称）。期初导入时直接放行的和 V73 以前的放行为空。 */
    private String factoryTestStatus;

    /** 上市放行当时生产方的问题（不在合格名录、许可证过期、已停止委托），没有问题的为空。 */
    private String factoryNote;

    /** 物料检验放行时来源的核对结果（ApprovedSourceRule.State 的名称）。期初批次、拒收和 V88 以前的放行为空。 */
    private String sourceStatus;

    /** 物料检验放行时的来料验收情况（ReceiptCheckRule.Status 的名称）。期初批次、拒收和 V92 以前的放行为空。 */
    private String receiptStatus;

    /** 来料验收有不符仍放行的，质量部门写的处理说明。 */
    private String receiptNote;

    /** 物料检验放行时关键原料的留样情况（KeyMaterialRule.State 的名称）。不在关键原料目录内的、期初批次、拒收和 V95 以前的放行为空。 */
    private String sampleStatus;

    /** 上市放行时选了几份出厂检验报告文件（明细在 release_file）。只有委托生产的批次记，自产、期初和 V91 以前的放行为空。 */
    private Integer reportFileCount;

    /** 自产批次在系统里没有批生产记录的，放行时写明纸质记录在哪里、谁审核过。 */
    private String batchRecordNote;
}
