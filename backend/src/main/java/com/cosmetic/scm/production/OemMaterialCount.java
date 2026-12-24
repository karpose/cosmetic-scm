package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.FactoryRecordMethod;
import com.cosmetic.scm.domain.MaterialCountStatus;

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

/** 寄存物料对账：受托厂按批报实盘数量，和寄存仓账面比。 */
@Entity
@Table(name = "oem_material_count")
@Getter
@Setter
@NoArgsConstructor
public class OemMaterialCount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String countNo;

    private Long factoryId;

    private Long warehouseId;

    private LocalDate countedOn;

    @Enumerated(EnumType.STRING)
    private FactoryRecordMethod method;

    private String counter;

    /** 实物有、账上没有的料。 */
    private String extraNote;

    private int batchCount;

    private int diffCount;

    @Enumerated(EnumType.STRING)
    private MaterialCountStatus status;

    private String resolveNote;

    private String resolvedBy;

    private LocalDateTime resolvedAt;

    /** 按实盘调整账面的盘点单号。 */
    private String invDocNo;

    private String createdBy;

    private LocalDateTime createdAt;
}
