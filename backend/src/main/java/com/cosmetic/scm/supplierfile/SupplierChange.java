package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.SupplierChangeSource;
import com.cosmetic.scm.domain.SupplierChangeStatus;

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

/** 物料供应商的条件变化和质量部门的评估。 */
@Entity
@Table(name = "supplier_change")
@Getter
@Setter
@NoArgsConstructor
public class SupplierChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 系统编号（GB-日期-流水）。 */
    private String changeNo;

    private Long supplierId;

    /** SupplierChangeType，逗号分隔。 */
    private String changeTypes;

    @Enumerated(EnumType.STRING)
    private SupplierChangeSource source;

    private LocalDate foundOn;

    private String description;

    /** 高风险变化可勾选暂停新下单，评估放行或重新审核通过后解除。 */
    private boolean pauseOrder = false;

    @Enumerated(EnumType.STRING)
    private SupplierChangeStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String opinion;

    /** 需要整改时生成的 CAPA。 */
    private Long capaId;

    private String assessedBy;

    private LocalDateTime assessedAt;

    private String cancelReason;

    private String cancelledBy;

    private LocalDateTime cancelledAt;
}
