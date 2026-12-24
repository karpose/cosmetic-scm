package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDateTime;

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

import com.cosmetic.scm.domain.PriceChangeStatus;

/** 委外加工费改价申请：改后高于基准时，另一个人签批后才写到委托单上。 */
@Entity
@Table(name = "mo_fee_change")
@Getter
@Setter
@NoArgsConstructor
public class MoFeeChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    @Enumerated(EnumType.STRING)
    private PriceChangeStatus status;

    private BigDecimal oldFee;
    private BigDecimal oldTaxRate;
    private BigDecimal baseFee;
    private BigDecimal unitFee;
    private BigDecimal taxRate;
    private String reason;
    private String requestedBy;
    private LocalDateTime requestedAt;
    private String decidedBy;
    private LocalDateTime decidedAt;
    private String decisionNote;
}
