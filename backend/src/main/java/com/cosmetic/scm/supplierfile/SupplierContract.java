package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.ContractStatus;
import com.cosmetic.scm.domain.SupplierContractKind;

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

/** 和一家物料供应商签的采购合同或质量协议，签字扫描件在附件里。 */
@Entity
@Table(name = "supplier_contract")
@Getter
@Setter
@NoArgsConstructor
public class SupplierContract {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 系统编号（CG-日期-流水）。 */
    private String contractNo;

    /** 双方签署文本上的编号。 */
    private String extNo;

    private Long supplierId;

    @Enumerated(EnumType.STRING)
    private SupplierContractKind kind;

    private String title;

    private LocalDate signedOn;

    private LocalDate validFrom;

    /** 空的是没有约定结束日期。 */
    private LocalDate validTo;

    /** 覆盖哪些物料，只是文字，系统不核对。 */
    private String scopeText;

    @Enumerated(EnumType.STRING)
    private ContractStatus status;

    /** 签批时确认写明了的约定（SupplierContractTerm），逗号分隔。 */
    private String terms;

    private String createdBy;

    private LocalDateTime createdAt;

    private String submittedBy;

    private LocalDateTime submittedAt;

    private String rejectNote;

    private String approvedBy;

    private LocalDateTime approvedAt;

    /** 终止或作废的人、时间和原因。 */
    private String endedBy;

    private LocalDateTime endedAt;

    private String endReason;
}
