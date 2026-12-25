package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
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

import com.cosmetic.scm.domain.ChargeKind;
import com.cosmetic.scm.domain.ChargeStatus;

/** 向受托厂扣款：冲减加工费、赔偿物料损失等。受托厂确认后，在下一张委外对账单里扣。 */
@Entity
@Table(name = "oem_charge")
@Getter
@Setter
@NoArgsConstructor
public class OemCharge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String chargeNo;
    private Long factoryId;
    private Long moId;

    /** 对应的成品批次，整批报废的没有。 */
    private Long batchId;

    @Enumerated(EnumType.STRING)
    private ChargeKind kind;

    /** 含税金额，正数。 */
    private BigDecimal amount;
    private BigDecimal taxRate;
    private String reason;

    @Enumerated(EnumType.STRING)
    private ChargeStatus status;

    private String disputeNote;
    private String confirmedBy;
    private LocalDateTime confirmedAt;

    /** 不用门户的，书面确认的日期和凭证。 */
    private LocalDate confirmedOn;
    private String confirmReference;

    /** 扣在哪张对账单里。作废对账单时清空。 */
    private Long statementId;

    private String createdBy;
    private LocalDateTime createdAt;
    private String cancelledBy;
    private LocalDateTime cancelledAt;
    private String cancelReason;
}
