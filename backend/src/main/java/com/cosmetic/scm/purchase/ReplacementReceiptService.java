package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.approvedlist.ApprovedSources;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.purchase.PurchaseService.ReceiveLineReq;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.supplierreturn.SupplierReplacement;
import com.cosmetic.scm.supplierreturn.SupplierReplacementRepository;
import com.cosmetic.scm.supplierreturn.SupplierReturn;
import com.cosmetic.scm.supplierreturn.SupplierReturnRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 换货到货：和采购收货一样进待检、登记来料验收，批次来源仍是原采购单，所以放行后按原单价结算。
 * 不动原采购单的已收数量、状态和收货日期：原单已经收过那一次，准时率按那一次算。
 */
@Service
@RequiredArgsConstructor
public class ReplacementReceiptService {

    private final SupplierReturnRepository returns;
    private final SupplierReplacementRepository replacements;
    private final PurchaseOrderRepository orders;
    private final PoLineRepository lines;
    private final PurchaseService purchase;
    private final ReceiptCheckService receiptChecks;
    private final ApprovedSources approvedSources;
    private final InventoryService inventory;
    private final MasterLookup lookup;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final TimeProvider time;

    /** 一次收一个批号。check：来料验收，没填的放行前补登。 */
    public record ReceiveReq(@NotNull(message = "请填写收货数量") @Positive(message = "数量要大于 0") @Qty BigDecimal qty,
                             @NotBlank(message = "请填写供应商批号") @Size(max = 60) String extBatchNo,
                             LocalDate mfgDate, LocalDate expDate,
                             @NotNull(message = "请选择仓库") Long warehouseId,
                             @Size(max = 100, message = "生产企业名称最多 100 字") String makerName,
                             @Valid ReceiptCheckService.CheckReq check) {
    }

    /** 还能收多少由退供单算，所以先锁退供单，必须是事务第一句。返回新批号。 */
    @LocksFirst
    @Transactional
    public String receive(Long returnId, ReceiveReq req) {
        SupplierReturn r = returns.lockById(returnId).orElseThrow(() -> BizException.notFound("退供单"));
        if (!r.awaitingReplacement()) {
            throw new BizException("退供单 " + r.getReturnNo() + " 没有在等的换货，不能收货");
        }
        Batch bad = inventory.batch(r.getBatchId());
        Item item = lookup.item(bad.getItemId());
        if (req.qty().compareTo(r.replaceLeft()) > 0) {
            throw new BizException(item.getName() + " 本次收货 " + plain(req.qty()) + " 超过还没换回的 " + plain(r.replaceLeft())
                    + "。多出来的请退回供应商，要留下的另下采购单");
        }
        PurchaseOrder po = orders.findByPoNo(bad.getSourceNo()).orElseThrow(() -> BizException.notFound("采购单"));
        String ordered = lines.findByPoIdOrderByLineNo(po.getId()).stream().filter(l -> l.getItemId().equals(item.getId()))
                .map(PoLine::getMakerName).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        var listed = approvedSources.ofSuppliers(List.of(po.getSupplierId()));
        Batch b = purchase.quarantine(po, item, new ReceiveLineReq(null, req.qty(), req.extBatchNo(), req.mfgDate(), req.expDate(), req.warehouseId(),
                req.makerName(), req.check()), listed, r.getReturnNo());

        List<String> warnings = new ArrayList<>(purchase.arrivalWarnings(po, item, b.getMakerName(), ordered, listed));
        if (b.getExtBatchNo().equals(bad.getExtBatchNo())) {
            warnings.add("供应商批号和退回的那批相同（" + b.getExtBatchNo() + "），请核对是不是把原来的货又发回来了");
        }
        if (req.check() == null) {
            warnings.add("还没登记来料验收 " + b.getBatchNo());
        } else {
            ReceiptCheck check = receiptChecks.save(b, item, req.check());
            if (check.status() == ReceiptCheckRule.Status.ISSUE) {
                warnings.add(item.getName() + " 来料验收：" + ReceiptCheckService.describe(check, item));
            }
        }

        SupplierReplacement x = new SupplierReplacement();
        x.setReturnId(r.getId());
        x.setBatchId(b.getId());
        x.setQty(req.qty());
        x.setReceivedBy(currentUser.usernameOrSystem());
        x.setReceivedAt(time.now());
        replacements.save(x);
        r.setReplacedQty(r.getReplacedQty().add(req.qty()));
        r.clearReplaceShipping();
        returns.save(r);
        audit.log("换货到货", r.getReturnNo(), po.getPoNo() + "，" + item.getName() + " " + plain(req.qty()) + "，生成待检批次 " + b.getBatchNo()
                + (r.replaceLeft().signum() > 0 ? "，还差 " + plain(r.replaceLeft()) : "，已全部换回")
                + (warnings.isEmpty() ? "" : "。收货时提醒：" + String.join("；", warnings)));
        return b.getBatchNo();
    }

    /** 收货前的提醒，和采购收货同一套。 */
    @Transactional(readOnly = true)
    public List<String> warnings(Long returnId) {
        SupplierReturn r = returns.findById(returnId).orElseThrow(() -> BizException.notFound("退供单"));
        Batch bad = inventory.batch(r.getBatchId());
        PurchaseOrder po = orders.findByPoNo(bad.getSourceNo()).orElseThrow(() -> BizException.notFound("采购单"));
        return purchase.supplierWarnings(po, List.of(lookup.item(bad.getItemId())));
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
