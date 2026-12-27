package com.cosmetic.scm.qms;

import java.time.LocalDateTime;

import com.cosmetic.scm.domain.AuditType;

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

/** 供应商与受托生产企业年度审核计划。 */
@Entity
@Table(name = "supplier_audit_plan")
@Getter
@Setter
@NoArgsConstructor
public class SupplierAuditPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Integer planYear;

    private Long partnerId;

    @Enumerated(EnumType.STRING)
    private AuditType auditType;

    private Integer plannedMonth;

    /** PLANNED / DONE / CANCELLED */
    private String status;

    private Long auditId;

    private String note;

    private String createdBy;

    private LocalDateTime createdAt;
}
