package com.cosmetic.scm.purchase;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoStatus;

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

@Entity
@Table(name = "purchase_order")
@Getter
@Setter
@NoArgsConstructor
public class PurchaseOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String poNo;

    private Long supplierId;

    private LocalDate orderDate;

    @Enumerated(EnumType.STRING)
    private PoStatus status;

    private String createdBy;

    private LocalDateTime createdAt;

    private String closeReason;

    private String closedBy;

    private LocalDateTime closedAt;

    /** 采购期望到货日，选填。 */
    private LocalDate expectedDate;

    /** 供应商当前回复的交期，可以改。 */
    private LocalDate promisedDate;

    /** 第一次承诺的交期，不再变。准时率按它算，否则改一次交期就能把迟到变成准时。 */
    private LocalDate firstPromisedDate;

    private LocalDateTime supplierConfirmedAt;

    private String supplierConfirmedBy;

    private LocalDateTime supplierRejectedAt;

    private String supplierRejectedBy;

    private String supplierRejectReason;

    private LocalDate lastReceivedOn;

    /** 待审批的不能收货，供应商看不到。 */
    @Enumerated(EnumType.STRING)
    private PoApproval approvalStatus = PoApproval.NONE;

    /** 为什么要审批，不写金额。 */
    private String approvalReason;

    private String approvedBy;

    private LocalDateTime approvedAt;

    private String approvalNote;

    /** 待审批期间最后改单价或数量的人，不能审批这张单。 */
    private String editedBy;

    /** 第几版，生效的变更和改价各加 1。 */
    private int revisionNo = 1;

    private LocalDateTime revisedAt;

    /** 供应商能看到的：不用审批的和已经批准的。 */
    public boolean visibleToSupplier() {
        return approvalStatus == PoApproval.NONE || approvalStatus == PoApproval.APPROVED;
    }

    /** 变更数量、加行、改生产企业或改价生效后升版，并清除供应商确认与拒单状态（第一次承诺交期不变）。 */
    void revise(LocalDateTime at) {
        revisionNo++;
        revisedAt = at;
        supplierConfirmedAt = null;
        supplierConfirmedBy = null;
        supplierRejectedAt = null;
        supplierRejectedBy = null;
        supplierRejectReason = null;
    }
}
