package com.cosmetic.scm.supplierreturn;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.SupplierReturnStatus;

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

/** 退货给供应商：一个批次、一个仓库、一个数量。质量签批时才扣库存，支持登记退货物流与供应商门户签收确认。 */
@Entity
@Table(name = "supplier_return")
@Getter
@Setter
@NoArgsConstructor
public class SupplierReturn {

    public enum ReceiptSource {
        PORTAL, OFFLINE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String returnNo;

    private Long supplierId;

    private Long batchId;

    private Long warehouseId;

    private BigDecimal qty;

    private String reason;

    /** 退回受托厂的不合格成品怎么处理；退给供应商的物料为空。 */
    @Enumerated(EnumType.STRING)
    private com.cosmetic.scm.domain.ReturnHandling handling;

    @Enumerated(EnumType.STRING)
    private SupplierReturnStatus status;

    private String cancelReason;

    private String signedBy;

    private LocalDateTime signedAt;

    /** 已经在哪张对账单里算过。结算前退的减了数量，结算后退的做了冲减。 */
    private Long settledStatementId;

    /** 退货物流承运商（如顺丰、德邦、专车）。 */
    private String carrier;

    /** 退货物流运单号。 */
    private String trackingNo;

    /** 登记退货发货人。 */
    private String shippedBy;

    /** 登记退货发货时间。 */
    private LocalDateTime shippedAt;

    /** 门户确认人或采购代录人。 */
    private String supplierConfirmedBy;

    /** 确认或代录的系统登记时间。 */
    private LocalDateTime supplierConfirmedAt;

    /** 签收备注。 */
    private String supplierNote;

    @Enumerated(EnumType.STRING)
    private ReceiptSource receiptSource;

    /** 线下回单记载的实际签收日期。 */
    private LocalDate receivedOn;

    private String receiptReference;

    private String createdBy;

    private LocalDateTime createdAt;

    /** 要供应商换货。假的按退货冲减；退回受托厂的一律是假。 */
    private boolean replaceGoods;

    /** 我们期望换货什么时候到。 */
    private LocalDate replaceExpectedOn;

    /** 供应商回复的到货日期。 */
    private LocalDate replacePromisedOn;

    private LocalDate replaceShippedOn;

    private String replaceCarrier;

    private String replaceTrackingNo;

    private String replaceReplyBy;

    private LocalDateTime replaceReplyAt;

    /** 已经换回多少。 */
    private BigDecimal replacedQty = BigDecimal.ZERO;

    /** 剩下的不换了：谁、什么时候、为什么。 */
    private String replaceClosedBy;

    private LocalDateTime replaceClosedAt;

    private String replaceCloseReason;

    /** 质量签批以后还在等换货。 */
    public boolean awaitingReplacement() {
        return status == SupplierReturnStatus.DONE && replaceGoods && replaceClosedAt == null && replaceLeft().signum() > 0;
    }

    public BigDecimal replaceLeft() {
        return qty.subtract(replacedQty).max(BigDecimal.ZERO);
    }

    /** 收货或重新约定以后，上一次发货的物流不再适用。 */
    public void clearReplaceShipping() {
        replaceShippedOn = null;
        replaceCarrier = null;
        replaceTrackingNo = null;
    }

    /** 换货该什么时候到：供应商回复的优先。 */
    public LocalDate replaceDueOn() {
        return replacePromisedOn != null ? replacePromisedOn : replaceExpectedOn;
    }

    public boolean awaitingReceipt() {
        return status == SupplierReturnStatus.DONE && shippedAt != null && supplierConfirmedAt == null;
    }
}
