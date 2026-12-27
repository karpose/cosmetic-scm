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

/** 采购单变更的一行。poLineId 为空的是新加的行，单价、税率只有新加的行填；生产企业新加或变更时填。 */
@Entity
@Table(name = "po_change_line")
@Getter
@Setter
@NoArgsConstructor
public class PoChangeLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long changeId;
    private Long poLineId;
    private Long itemId;
    private BigDecimal oldQty;
    private BigDecimal qty;
    private BigDecimal unitPrice;
    private BigDecimal taxRate;
    private String oldMakerName;
    private String makerName;
}
