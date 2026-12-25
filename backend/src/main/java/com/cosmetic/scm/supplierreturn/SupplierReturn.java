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

    public boolean awaitingReceipt() {
        return status == SupplierReturnStatus.DONE && shippedAt != null && supplierConfirmedAt == null;
    }
}
