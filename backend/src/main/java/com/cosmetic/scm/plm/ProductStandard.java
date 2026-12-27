package com.cosmetic.scm.plm;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.StandardStatus;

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

/** 产品执行的标准的一版（资料管理规定第三十条）。登记在主规格上，几个规格共用；标准编号就是注册证或备案编号，不另存。 */
@Entity
@Table(name = "product_standard")
@Getter
@Setter
@NoArgsConstructor
public class ProductStandard {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long fgItemId;
    private Long changeId;

    private Integer versionNo;

    /** 全成分按哪个配方版本列 */
    private Long formulaVersionId;

    @Enumerated(EnumType.STRING)
    private StandardStatus status;

    private String processSummary;

    private String usageMethod;

    private String warnings;

    private String storageCondition;

    private Integer shelfMonths;

    /** 使用期限的其他说明，如开封后使用期限 */
    private String shelfNote;

    private String changeNote;

    private String rejectNote;

    private String createdBy;

    private LocalDateTime createdAt;

    private String signedBy;

    private LocalDateTime signedAt;
}
