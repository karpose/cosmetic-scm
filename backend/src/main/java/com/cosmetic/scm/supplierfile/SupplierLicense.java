package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.SupplierLicenseType;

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

/** 物料供应商的一份证照。内容不改：换证另存一条并记下换成了哪条，录错的写原因作废。 */
@Entity
@Table(name = "supplier_license")
@Getter
@Setter
@NoArgsConstructor
public class SupplierLicense {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long supplierId;

    @Enumerated(EnumType.STRING)
    private SupplierLicenseType licenseType;

    private String licenseNo;

    private String scopeText;

    private LocalDate issuedOn;

    /** 空的是长期有效。 */
    private LocalDate expiresOn;

    /** 下单必需：过期后不能下单。 */
    private boolean required;

    private String createdBy;

    private LocalDateTime createdAt;

    private Long replacedById;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String voidReason;
}
