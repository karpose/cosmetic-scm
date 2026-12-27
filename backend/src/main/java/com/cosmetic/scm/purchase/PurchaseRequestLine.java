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

@Entity
@Table(name = "purchase_request_line")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseRequestLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long requestId;
    private int lineNo;
    private Long itemId;
    private BigDecimal qty;

    /** 规格、指定供应商等给采购看的说明。 */
    private String note;
}
