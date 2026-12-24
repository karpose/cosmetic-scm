package com.cosmetic.scm.purchase;

import java.math.BigDecimal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 改价申请的一行。原价和对照价存申请时的值。 */
@Entity
@Table(name = "po_price_change_line")
@Getter
@Setter
@NoArgsConstructor
public class PoPriceChangeLine {

    /** 对照的是定标价。 */
    public static final String AWARD = "AWARD";
    /** 对照的是下单日有效的协议价。 */
    public static final String CONTRACT = "CONTRACT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long changeId;
    private Long poLineId;
    private BigDecimal oldPrice;
    private BigDecimal oldTaxRate;
    private BigDecimal unitPrice;
    private BigDecimal taxRate;
    private BigDecimal referencePrice;
    private String referenceType;
}
