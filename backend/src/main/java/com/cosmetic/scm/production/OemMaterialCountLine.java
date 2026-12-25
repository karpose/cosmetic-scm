package com.cosmetic.scm.production;

import java.math.BigDecimal;

import com.cosmetic.scm.domain.MaterialResolution;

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

/** 寄存物料对账的一个批次。 */
@Entity
@Table(name = "oem_material_count_line")
@Getter
@Setter
@NoArgsConstructor
public class OemMaterialCountLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long countId;

    private Long batchId;

    private Long itemId;

    private BigDecimal bookQty;

    private BigDecimal countedQty;

    private String note;

    @Enumerated(EnumType.STRING)
    private MaterialResolution resolution;

    private String resolveNote;
}
