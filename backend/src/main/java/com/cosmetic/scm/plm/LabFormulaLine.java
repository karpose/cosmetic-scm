package com.cosmetic.scm.plm;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 实验室分相研发配方行：按相序（A/B/C/D/E）与百分比（合计 100%）记录，允许暂未建码的试样原料。 */
@Entity
@Table(name = "lab_formula_line")
@Getter
@Setter
@NoArgsConstructor
public class LabFormulaLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long labFormulaId;

    private int lineNo;

    private String phase;

    private Long itemId;

    private String ingredientName;

    private BigDecimal pct;

    private String purpose;

    private String note;
}
