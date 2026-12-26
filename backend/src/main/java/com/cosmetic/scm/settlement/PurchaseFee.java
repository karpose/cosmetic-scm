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

import com.cosmetic.scm.domain.FeeKind;
import com.cosmetic.scm.domain.FeeStatus;

/** 采购杂费：运费、模具费等不对应批次的费用。审批后进这家单位的下一张对账单。 */
@Entity
@Table(name = "purchase_fee")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseFee {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String feeNo;

    /** 付给谁：供应商或受托厂。 */
    private Long partnerId;

    @Enumerated(EnumType.STRING)
    private FeeKind kind;

    /** 含税金额，正数。 */
    private BigDecimal amount;
    private BigDecimal taxRate;
    private LocalDate incurredOn;

    /** 对方在对账单上看得到。 */
    private String description;

    /** 和哪张单有关，选填，最多一个。可以是别家的单子，只作备查，不影响结算。 */
    private Long poId;
    private Long moId;

    @Enumerated(EnumType.STRING)
    private FeeStatus status;

    private String createdBy;
    private LocalDateTime createdAt;
    private String approvedBy;
    private LocalDateTime approvedAt;

    /** 进了哪张对账单。作废对账单时清空。 */
    private Long statementId;

    private String cancelledBy;
    private LocalDateTime cancelledAt;
    private String cancelReason;

    public String statusLabel() {
        return statementId != null ? "已进对账单" : status.getLabel();
    }
}
