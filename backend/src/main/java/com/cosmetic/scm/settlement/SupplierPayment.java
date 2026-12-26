package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 付款与退款记录。对账单和预付款共用一张表：预付款的付款、退回没有 statementId，抵扣（PREPAY）两个都有。 */
@Entity
@Table(name = "supplier_payment")
@Getter
@Setter
@NoArgsConstructor
public class SupplierPayment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 预付款的付款和退回为空。 */
    private Long statementId;

    /** 对账单直接收付的为空。 */
    private Long prepaymentId;

    /** PAY=付款，REFUND=供应商退款，PREPAY=用预付款抵扣（撤回审批时另记一条负数）。 */
    private String paymentType = "PAY";

    private LocalDate payDate;

    private BigDecimal amount;

    private String referenceNo;

    /** 外部财务/银企直连付款水单号，用于回调核销幂等。 */
    private String extPaymentNo;

    private String createdBy;

    private LocalDateTime createdAt;
}
