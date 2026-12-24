package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.MaterialDisposalKind;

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

/** 留在受托厂的余料退回自有仓或销毁。批次和数量在对应的库存作业单（inv_doc）里。 */
@Entity
@Table(name = "oem_material_disposal")
@Getter
@Setter
@NoArgsConstructor
public class OemMaterialDisposal {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String disposalNo;

    @Enumerated(EnumType.STRING)
    private MaterialDisposalKind kind;

    private Long factoryId;

    private Long warehouseId;

    private Long invDocId;

    private LocalDate handledOn;

    private String reason;

    /** 销毁方式，退回的为空。 */
    private String methodNote;

    private String witness;

    private String signedByName;

    private String createdBy;

    private LocalDateTime createdAt;
}
