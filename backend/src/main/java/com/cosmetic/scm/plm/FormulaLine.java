package com.cosmetic.scm.plm;

import java.math.BigDecimal;

import com.cosmetic.scm.domain.SupplyMode;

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

/** 配方版本的一行。版本一旦生效就不再改动。 */
@Entity
@Table(name = "formula_line")
@Getter
@Setter
@NoArgsConstructor
public class FormulaLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long versionId;

    private Integer lineNo;

    private Long itemId;

    private BigDecimal qtyPer;

    @Enumerated(EnumType.STRING)
    private SupplyMode supplyMode;

    /** 可选：指定该配方行采用的已签批原料生产商资料（raw_material_profile.id），用于全成分表精准展开。 */
    private Long rawProfileId;

    /** 工艺损耗率（%），默认 0。 */
    private BigDecimal scrapPct = BigDecimal.ZERO;
}
