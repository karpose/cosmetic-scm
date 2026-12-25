package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.PrepaymentStatus;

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

/** 付给供应商或受托厂的预付款、定金。付款、抵扣、退回的每一笔在 supplier_payment，这里存累计数。 */
@Entity
@Table(name = "supplier_prepayment")
@Getter
@Setter
@NoArgsConstructor
public class SupplierPrepayment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String prepayNo;
    private Long partnerId;

    /** 采购单和委托单二选一。 */
    private Long poId;
    private Long moId;

    private BigDecimal amount;

    /** 付款约定，如“合同约定下单付 30%”。 */
    private String terms;

    /** 约定的付款日期。 */
    private LocalDate dueOn;

    @Enumerated(EnumType.STRING)
    private PrepaymentStatus status;

    private String createdBy;
    private LocalDateTime createdAt;
    private String approvedBy;
    private LocalDateTime approvedAt;
    private LocalDate paidOn;
    private BigDecimal usedAmount = BigDecimal.ZERO;
    private BigDecimal refundedAmount = BigDecimal.ZERO;
    private String cancelledBy;
    private LocalDateTime cancelledAt;
    private String cancelReason;

    /** 付了还没抵扣、也没退回的。没付款的是 0。 */
    public BigDecimal balance() {
        return status == PrepaymentStatus.PAID ? amount.subtract(usedAmount).subtract(refundedAmount) : BigDecimal.ZERO;
    }

    /** 对应哪张单，和对账单明细比较用。 */
    public String orderKey() {
        return orderKey(poId, moId);
    }

    static String orderKey(Long poId, Long moId) {
        return poId != null ? "PO:" + poId : "MO:" + moId;
    }

    public String statusLabel() {
        if (status != PrepaymentStatus.PAID || balance().signum() > 0) {
            return status.getLabel();
        }
        return refundedAmount.signum() == 0 ? "已抵扣完" : usedAmount.signum() == 0 ? "已退回" : "已抵扣和退回";
    }
}
