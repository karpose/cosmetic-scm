package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.FilingApplyKind;
import com.cosmetic.scm.domain.FilingCancelKind;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;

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

/** 产品备案 / 注册记录。原料变更的配方版本必须有对应的已完成记录才能生效。 */
@Entity
@Table(name = "product_filing")
@Getter
@Setter
@NoArgsConstructor
public class ProductFiling {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long fgItemId;

    private Long formulaVersionId;

    @Enumerated(EnumType.STRING)
    private FilingType filingType;

    private String filingNo;

    @Enumerated(EnumType.STRING)
    private FilingStatus status;

    private LocalDate submittedDate;

    private LocalDate filedDate;

    private LocalDate expiryDate;

    private String note;

    private String createdBy;

    private LocalDateTime createdAt;

    /** 首次、变更、延续；V69 以前的为空。 */
    @Enumerated(EnumType.STRING)
    private FilingApplyKind applyKind;

    /** 最近一次送审的人，审核人不能是他。 */
    private String preparedBy;

    /** 审核通过的质量安全负责人；V69 以前提交的和主数据录入的为空。 */
    private String reviewedBy;

    private LocalDateTime reviewedAt;

    /** 审核通过时配方内容的 SHA-256。 */
    private String reviewedFormula;

    /** 登记完成的时间，同一天完成多条时用来判断哪条是现行的；V81 以前的为空。 */
    private LocalDateTime completedAt;

    /** 填报的是哪一版产品执行的标准；V85 以前的为空。 */
    private Long standardId;

    private LocalDate cancelledOn;

    @Enumerated(EnumType.STRING)
    private FilingCancelKind cancelKind;

    private String cancelReason;

    private String cancelledBy;

    /** 进口化妆品境内责任人名称（国产留空，V108）。 */
    private String domesticAgent;

    /** 境外生产企业质量管理体系或 GMP 证明文件编号/说明（国产留空，V108）。 */
    private String overseasGmpRef;
}
