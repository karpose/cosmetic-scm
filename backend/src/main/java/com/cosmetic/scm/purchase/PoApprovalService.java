package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.rules.PoApprovalRule;
import com.cosmetic.scm.purchase.PoPriceService.DecideReq;
import com.cosmetic.scm.purchase.PurchaseService.PoView;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 采购单审批：待审批的不能收货，供应商也看不到。审批人不能是下单人，也不能是审批前改过这张单的人。 */
@Service
@RequiredArgsConstructor
public class PoApprovalService {

    private final PurchaseOrderRepository orders;
    private final PoLineRepository lines;
    private final PoApprovals approvals;
    private final PurchaseService purchase;
    private final SignatureService signature;
    private final AuditService audit;
    private final TimeProvider time;

    /** seniorOnly：只能由财务或管理员审批。unpriced：有物料没填单价，补齐才能批。 */
    public record PendingView(PoView order, BigDecimal totalAmount, boolean seniorOnly, boolean unpriced) {
    }

    @Transactional(readOnly = true)
    public List<PendingView> pending() {
        List<PurchaseOrder> list = orders.findByApprovalStatusOrderById(PoApproval.PENDING);
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<PoLine>> byPo = lines.findByPoIdIn(list.stream().map(PurchaseOrder::getId).toList()).stream()
                .collect(Collectors.groupingBy(PoLine::getPoId));
        PurchaseRule rule = approvals.rule();
        return purchase.views(list).stream().map(v -> {
            List<PoLine> own = byPo.getOrDefault(v.id(), List.of());
            return new PendingView(v, PoApprovalRule.total(PoApprovals.amounts(own)),
                    approvals.level(rule, own) == PoApprovalRule.Level.SENIOR, PoApprovalRule.unpriced(PoApprovals.amounts(own)));
        }).toList();
    }

    /** 退回的采购单作废，改好后重新下单。下单人自己不想要了用“取消”。 */
    @Transactional
    @LocksFirst
    public PoView decide(Long poId, DecideReq req) {
        PurchaseOrder po = orders.lockById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        if (po.getApprovalStatus() != PoApproval.PENDING) {
            throw new BizException("采购单 " + po.getPoNo() + " " + po.getApprovalStatus().getLabel() + "，请刷新后再看");
        }
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(po.getCreatedBy()) || signer.getUsername().equals(po.getEditedBy())) {
            throw new BizException("审批人不能是下单人或改过这张单的人，请由另一位有采购价格权限的同事审批");
        }
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (req.approve()) {
            List<PoLine> own = lines.findByPoIdOrderByLineNo(poId);
            if (approvals.rule().getApproveFrom() != null && PoApprovalRule.unpriced(PoApprovals.amounts(own))) {
                throw new BizException("有物料没填单价，算不出采购金额，请补齐单价后再审批");
            }
            PoApprovals.requireSigner(signer, approvals.level(approvals.rule(), own));
            // 等审批期间供应商和物料的状态可能变了
            purchase.requireStillOrderable(po, own);
            po.setApprovalStatus(PoApproval.APPROVED);
        } else {
            if (note == null) {
                throw new BizException("退回时请写明原因");
            }
            po.setApprovalStatus(PoApproval.REJECTED);
            po.setStatus(PoStatus.CANCELLED);
            po.setCloseReason("审批退回：" + (note.length() > 290 ? note.substring(0, 290) : note));
            po.setClosedBy(signer.getUsername());
            po.setClosedAt(time.now());
        }
        po.setApprovedBy(signer.getUsername());
        po.setApprovedAt(time.now());
        po.setApprovalNote(note);
        orders.save(po);
        audit.log(req.approve() ? "批准采购单" : "退回采购单", po.getPoNo(), "下单人 " + po.getCreatedBy() + "，审批原因：" + po.getApprovalReason(), note);
        return purchase.get(poId);
    }
}
