package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 申请的一行由哪一行采购满足、占多少。写入后不改；采购单取消或改数量后还算多少见 {@link RequestProgress}。 */
@Entity
@Table(name = "purchase_request_order")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseRequestOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long requestLineId;
    private Long poId;
    private Long poLineId;
    private BigDecimal qty;
    private String createdBy;
    private LocalDateTime createdAt;
}
