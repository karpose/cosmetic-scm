package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.domain.ShipmentStatus;
import com.cosmetic.scm.domain.rules.PoApprovalRule;
import com.cosmetic.scm.domain.rules.PriceRaiseRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.purchase.PoPriceService.DecideReq;
import com.cosmetic.scm.purchase.PurchaseService.PoLineReq;
import com.cosmetic.scm.purchase.PurchaseService.PoView;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.PriceAccess;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 采购单变更：改数量、加行，每次生效都是新的一版，供应商要重新确认。
 * 金额变大并达到审批线，或者多付的金额超出免签额度的，另一个人批准后才写到采购单上，批准前照原来的内容收货。
 */
@Service
@RequiredArgsConstructor
public class PoChangeService {

    private final PurchaseOrderRepository orders;
    private final PoLineRepository lines;
    private final PoChangeRepository changes;
    private final PoChangeLineRepository changeLines;
    private final PoPriceChangeRepository priceChanges;
    private final PoShipmentRepository shipments;
    private final PoShipmentLineRepository shipmentLines;
    private final PoApprovals approvals;
    private final PoPriceReferences references;
    private final PoRevisions revisions;
    private final PurchaseService purchase;
    private final com.cosmetic.scm.sourcing.SupplyTerms supplyTerms;
    private final com.cosmetic.scm.approvedlist.ApprovedSources approvedSources;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final TimeProvider time;

    /** qty：改成多少，不能少于已收和已通知发货的合计；一点都没收的行填 0 就是取消这一行。makerName 留空表示不改生产企业。 */
    public record QtyReq(@NotNull Long poLineId,
                         @NotNull(message = "请填写数量") @PositiveOrZero(message = "数量不能为负") @Qty BigDecimal qty,
                         @Size(max = 100, message = "生产企业名称最多 100 字") String makerName) {
        public QtyReq(Long poLineId, BigDecimal qty) {
            this(poLineId, qty, null);
        }
    }

    /** 新加的行，单价留空取今天的协议价。 */
    public record AddReq(@NotNull(message = "请选择物料") Long itemId, @NotNull(message = "请填写数量") @Positive(message = "数量要大于 0") @Qty BigDecimal qty,
                         @Positive(message = "单价要大于 0") @Digits(integer = 14, fraction = 4, message = "单价最多 14 位整数、4 位小数") BigDecimal unitPrice,
                         @DecimalMin(value = "0", message = "税率不能为负") @DecimalMax(value = "100", message = "税率不能超过 100") @Digits(integer = 3, fraction = 2, message = "税率最多 2 位小数") BigDecimal taxRate,
                         @Size(max = 100, message = "生产企业名称最多 100 字") String makerName) {
    }

    public record ChangeReq(@Valid List<QtyReq> lines, @Valid List<AddReq> added,
                            @NotBlank(message = "请填写变更原因") @Size(max = 300) String reason,
                            java.time.LocalDate expectedDate) {
        public ChangeReq(List<QtyReq> lines, List<AddReq> added, String reason) {
            this(lines, added, reason, null);
        }
    }

    /** oldQty 为空的是新加的行。单价只给有采购价格权限的岗位。 */
    public record LineView(String itemCode, String itemName, String unit, BigDecimal oldQty, BigDecimal qty, BigDecimal unitPrice, String oldMakerName, String makerName) {
    }

    public record ChangeView(Long id, Long poId, String poNo, String supplierName, PoChangeStatus status, String statusLabel,
                             String reason, String requestedBy, LocalDateTime requestedAt, String decidedBy, LocalDateTime decidedAt,
                             String decisionNote, Integer revisionNo, java.time.LocalDate oldExpectedDate, java.time.LocalDate newExpectedDate, List<LineView> lines) {
    }

    /** 等审批的变更。seniorOnly：只能由财务或管理员审批。 */
    public record PendingView(ChangeView change, BigDecimal beforeAmount, BigDecimal afterAmount, boolean seniorOnly) {
    }

    /** applied=false 表示已提交，等另一个人审批。 */
    public record ChangeResult(PoView order, boolean applied) {
    }

    /** 改完以后的样子，还没写库。after 里新加的行没有 id。 */
    private record Plan(List<PoLine> before, List<PoLine> after, List<PoLine> grown) {
    }

    @Transactional(readOnly = true)
    public List<ChangeView> history(Long poId) {
        return views(changes.findByPoIdOrderByIdDesc(poId));
    }

    @Transactional(readOnly = true)
    public List<PendingView> pending() {
        List<PoChange> list = changes.findByStatusOrderById(PoChangeStatus.PENDING);
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, PurchaseOrder> pos = orders.findAllById(list.stream().map(PoChange::getPoId).toList()).stream()
                .collect(Collectors.toMap(PurchaseOrder::getId, Function.identity()));
        Map<Long, List<PoLine>> byPo = lines.findByPoIdIn(pos.keySet()).stream().collect(Collectors.groupingBy(PoLine::getPoId));
        Map<Long, List<PoChangeLine>> byChange = revisions.linesOf(list);
        PurchaseRule rule = approvals.rule();
        Map<Long, ChangeView> views = views(list).stream().collect(Collectors.toMap(ChangeView::id, Function.identity()));
        return list.stream().map(c -> {
            Plan p = plan(pos.get(c.getPoId()), byPo.getOrDefault(c.getPoId(), List.of()), byChange.getOrDefault(c.getId(), List.of()));
            return new PendingView(views.get(c.getId()), PoApprovalRule.total(PoApprovals.amounts(p.before())),
                    PoApprovalRule.total(PoApprovals.amounts(p.after())), approvals.level(rule, p.after()) == PoApprovalRule.Level.SENIOR);
        }).toList();
    }

    @Transactional
    @LocksFirst
    public ChangeResult change(Long poId, ChangeReq req) {
        PurchaseOrder po = orders.lockById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        requireOpen(po);
        if (changes.existsByPoIdAndStatus(poId, PoChangeStatus.PENDING)) {
            throw new BizException("采购单 " + po.getPoNo() + " 有待审批的变更，请先审批或撤回");
        }
        if (priceChanges.existsByPoIdAndStatus(poId, PriceChangeStatus.PENDING)) {
            throw new BizException("采购单 " + po.getPoNo() + " 有待签批的改价申请，请先签批或退回");
        }
        boolean dateChanged = req.expectedDate() != null && !java.util.Objects.equals(req.expectedDate(), po.getExpectedDate());
        if (dateChanged && req.expectedDate().isBefore(time.today())) {
            throw new BizException("期望到货日不能早于今天");
        }
        List<PoLine> own = lines.findByPoIdOrderByLineNo(poId);
        List<PoChangeLine> wanted = wanted(po, own, req, dateChanged);
        Plan plan = plan(po, own, wanted);
        List<String> warnings = check(po, plan, wanted);

        PoChange c = new PoChange();
        c.setPoId(poId);
        c.setStatus(PoChangeStatus.PENDING);
        c.setReason(req.reason().trim());
        c.setRequestedBy(currentUser.usernameOrSystem());
        c.setRequestedAt(time.now());
        if (dateChanged) {
            c.setOldExpectedDate(po.getExpectedDate());
            c.setNewExpectedDate(req.expectedDate());
        }
        changes.save(c);
        for (PoChangeLine l : wanted) {
            l.setChangeId(c.getId());
            changeLines.save(l);
        }
        String detail = revisions.describe(c, wanted) + (warnings.isEmpty() ? "" : "。提醒：" + String.join("；", warnings));
        // 待审批的采购单直接改，审批人批的是改完以后的内容
        boolean draft = po.getApprovalStatus() == PoApproval.PENDING;
        if (!draft && needsApproval(po, plan)) {
            audit.log("申请采购单变更", po.getPoNo(), detail, c.getReason());
            return new ChangeResult(purchase.get(poId), false);
        }
        apply(po, c, plan);
        if (draft) {
            po.setEditedBy(c.getRequestedBy());
            List<String> reasons = approvals.reasons(po, plan.after(), false);
            if (!reasons.isEmpty()) {
                po.setApprovalReason(String.join("；", reasons));
            }
        }
        audit.log("变更采购单", po.getPoNo(), "第 " + po.getRevisionNo() + " 版：" + detail, c.getReason());
        return new ChangeResult(purchase.get(poId), true);
    }

    /** 申请人自己退回就是撤回，不能自己批准。 */
    @Transactional
    public PoView decide(Long changeId, DecideReq req) {
        Long poId = changes.findPoIdById(changeId).orElseThrow(() -> BizException.notFound("采购单变更"));
        PurchaseOrder po = orders.lockById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        PoChange c = changes.findById(changeId).orElseThrow(() -> BizException.notFound("采购单变更"));
        if (c.getStatus() != PoChangeStatus.PENDING) {
            throw new BizException("这次变更" + c.getStatus().getLabel() + "，不能重复审批");
        }
        AppUser signer = signature.verify(req.password());
        boolean own = signer.getUsername().equals(c.getRequestedBy());
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        List<PoChangeLine> wanted = changeLines.findByChangeIdInOrderById(List.of(changeId));
        if (req.approve()) {
            if (own) {
                throw new BizException("审批人不能是申请人，请由另一位有采购价格权限的同事审批");
            }
            if (po.getStatus() != PoStatus.OPEN && po.getStatus() != PoStatus.PARTIAL) {
                throw new BizException("采购单 " + po.getPoNo() + " " + po.getStatus().getLabel() + "，不能再变更。请退回，要加货的另开一张采购单");
            }
            // 申请以后可能又收了货、发了通知，按现在的情况再核对一遍
            Plan plan = plan(po, lines.findByPoIdOrderByLineNo(poId), wanted);
            check(po, plan, wanted);
            PoApprovals.requireSigner(signer, approvals.level(approvals.rule(), plan.after()));
            apply(po, c, plan);
        } else {
            if (note == null) {
                throw new BizException("退回时请写明原因");
            }
            c.setStatus(PoChangeStatus.REJECTED);
        }
        c.setDecidedBy(signer.getUsername());
        c.setDecidedAt(time.now());
        c.setDecisionNote(note);
        changes.save(c);
        audit.log(req.approve() ? "批准采购单变更" : own ? "撤回采购单变更" : "退回采购单变更", po.getPoNo(),
                (req.approve() ? "第 " + po.getRevisionNo() + " 版：" : "") + revisions.describe(c, wanted) + "，申请人 " + c.getRequestedBy()
                        + "，申请原因：" + c.getReason(), note);
        return purchase.get(poId);
    }

    // ---------- 内部 ----------

    private static void requireOpen(PurchaseOrder po) {
        if (po.getStatus() != PoStatus.OPEN && po.getStatus() != PoStatus.PARTIAL) {
            throw new BizException("采购单 " + po.getPoNo() + " 当前为" + po.getStatus().getLabel() + "，不能变更");
        }
    }

    private List<PoChangeLine> wanted(PurchaseOrder po, List<PoLine> own, ChangeReq req, boolean dateChanged) {
        Map<Long, PoLine> byId = own.stream().collect(Collectors.toMap(PoLine::getId, Function.identity()));
        Set<Long> items = own.stream().map(PoLine::getItemId).collect(Collectors.toCollection(HashSet::new));
        Set<Long> seen = new HashSet<>();
        List<PoChangeLine> out = new ArrayList<>();
        var listed = approvedSources.ofSuppliers(List.of(po.getSupplierId()));
        for (QtyReq r : req.lines() == null ? List.<QtyReq>of() : req.lines()) {
            PoLine line = byId.get(r.poLineId());
            if (line == null) {
                throw new BizException("这一行不属于采购单 " + po.getPoNo());
            }
            if (!seen.add(line.getId())) {
                throw new BizException("同一行重复填写了数量");
            }
            String newMaker = r.makerName() == null || r.makerName().isBlank() ? null
                    : listed.makerFor(po.getSupplierId(), line.getItemId(), r.makerName());
            boolean qtyChanged = r.qty().compareTo(line.getQty()) != 0;
            boolean makerChanged = newMaker != null && !java.util.Objects.equals(newMaker, line.getMakerName());
            if (!qtyChanged && !makerChanged) {
                continue;
            }
            PoChangeLine l = new PoChangeLine();
            l.setPoLineId(line.getId());
            l.setItemId(line.getItemId());
            l.setOldQty(line.getQty());
            l.setQty(r.qty());
            if (makerChanged) {
                l.setOldMakerName(line.getMakerName());
                l.setMakerName(newMaker);
            }
            out.add(l);
        }
        for (AddReq r : req.added() == null ? List.<AddReq>of() : req.added()) {
            Item item = lookup.item(r.itemId());
            if (!items.add(item.getId())) {
                throw new BizException(item.getName() + " 已在这张采购单里，请直接改那一行的数量");
            }
            PoLine line = purchase.newLine(po, 0, new PoLineReq(r.itemId(), r.qty(), r.unitPrice(), r.taxRate(), r.makerName()));
            PoChangeLine l = new PoChangeLine();
            l.setItemId(item.getId());
            l.setQty(line.getQty());
            l.setUnitPrice(line.getUnitPrice());
            l.setTaxRate(line.getTaxRate());
            l.setMakerName(line.getMakerName());
            out.add(l);
        }
        if (out.isEmpty() && !dateChanged) {
            throw new BizException("数量、生产企业和期望到货日都没有变化，也没有加物料");
        }
        return out;
    }

    private Plan plan(PurchaseOrder po, List<PoLine> own, List<PoChangeLine> wanted) {
        Map<Long, PoChangeLine> byLine = wanted.stream().filter(l -> l.getPoLineId() != null)
                .collect(Collectors.toMap(PoChangeLine::getPoLineId, Function.identity()));
        List<PoLine> after = new ArrayList<>();
        List<PoLine> grown = new ArrayList<>();
        int no = 0;
        for (PoLine l : own) {
            PoLine next = copy(l);
            PoChangeLine w = byLine.get(l.getId());
            if (w != null) {
                next.setQty(w.getQty());
                if (w.getMakerName() != null) {
                    next.setMakerName(w.getMakerName());
                }
            }
            after.add(next);
            boolean makerChanged = w != null && w.getMakerName() != null && !java.util.Objects.equals(w.getMakerName(), l.getMakerName());
            if (next.getQty().compareTo(l.getQty()) > 0 || makerChanged) {
                grown.add(next);
            }
            no = Math.max(no, l.getLineNo());
        }
        for (PoChangeLine w : wanted) {
            if (w.getPoLineId() != null) {
                continue;
            }
            PoLine l = new PoLine();
            l.setPoId(po.getId());
            l.setLineNo(++no);
            l.setItemId(w.getItemId());
            l.setQty(w.getQty());
            l.setReceivedQty(BigDecimal.ZERO);
            l.setUnitPrice(w.getUnitPrice());
            l.setTaxRate(w.getTaxRate());
            l.setMakerName(w.getMakerName());
            l.setAddedOn(time.today());
            after.add(l);
            grown.add(l);
        }
        return new Plan(own, after, grown);
    }

    /** 数量能不能这样改，加量、加行和改生产企业按下单的规则再核对，返回只提醒的说明。 */
    private List<String> check(PurchaseOrder po, Plan plan, List<PoChangeLine> wanted) {
        Map<Long, BigDecimal> notified = notified(po.getId());
        Set<Long> touched = wanted.stream().map(PoChangeLine::getPoLineId).collect(Collectors.toSet());
        for (PoLine l : plan.after()) {
            if (l.getId() == null || !touched.contains(l.getId())) {
                continue;
            }
            BigDecimal shipped = notified.getOrDefault(l.getId(), BigDecimal.ZERO);
            if (l.getQty().compareTo(l.getReceivedQty().add(shipped)) < 0) {
                throw new BizException(lookup.item(l.getItemId()).getName() + " 已收 " + PoRevisions.plain(l.getReceivedQty())
                        + (shipped.signum() > 0 ? "，供应商已通知发货 " + PoRevisions.plain(shipped) : "") + "，数量不能少于合计 " + PoRevisions.plain(l.getReceivedQty().add(shipped)));
            }
        }
        if (plan.after().stream().allMatch(l -> l.getQty().signum() == 0)) {
            throw new BizException("所有物料都改成 0 了，不要这张单请直接取消采购单");
        }
        if (plan.grown().isEmpty()) {
            return List.of();
        }
        boolean qtyIncreased = plan.grown().stream().anyMatch(l -> l.getId() == null
                || plan.before().stream().filter(b -> b.getId().equals(l.getId())).anyMatch(b -> l.getQty().compareTo(b.getQty()) > 0));
        if (qtyIncreased && approvals.rule().getApproveFrom() != null && PoApprovalRule.unpriced(PoApprovals.amounts(plan.after()))
                && po.getApprovalStatus() != PoApproval.PENDING) {
            throw new BizException("设了采购审批线，要先补齐每一行的单价才能加货");
        }
        List<String> out = new ArrayList<>(purchase.requireOrderable(po.getSupplierId(), plan.grown().stream()
                .map(l -> new PoLineReq(l.getItemId(), l.getQty(), null, null, l.getMakerName())).toList()));
        var terms = supplyTerms.of(po.getSupplierId(), plan.grown().stream().map(PoLine::getItemId).collect(Collectors.toSet()));
        List<String> lotProblems = new ArrayList<>();
        for (PoLine l : plan.grown()) {
            if (l.getQty().signum() > 0) {
                Item item = lookup.item(l.getItemId());
                lotProblems.addAll(terms.problems(po.getSupplierId(), item.getId(), item.getName(), l.getQty(), item.getUnit()));
            }
        }
        if (!lotProblems.isEmpty()) {
            if (approvals.rule().isEnforceSupplyTerm()) {
                throw new BizException(String.join("；", lotProblems) + "，按当前采购规则不能变更");
            }
            out.addAll(lotProblems);
        }
        return out;
    }

    private boolean needsApproval(PurchaseOrder po, Plan plan) {
        PurchaseRule r = approvals.rule();
        if (PoApprovalRule.increaseNeedsApproval(PoApprovals.amounts(plan.before()), PoApprovals.amounts(plan.after()), r.getApproveFrom(), r.getSeniorFrom())) {
            return true;
        }
        List<PriceRaiseRule.Line> after = references.compare(po, plan.after());
        return PriceRaiseRule.excess(after).compareTo(PriceRaiseRule.excess(references.compare(po, plan.before()))) > 0
                && !PriceRaiseRule.withinFree(after, r.getRaiseFreeMode(), r.getRaiseFreeValue());
    }

    private void apply(PurchaseOrder po, PoChange c, Plan plan) {
        Map<Long, PoLine> stored = plan.before().stream().collect(Collectors.toMap(PoLine::getId, Function.identity()));
        for (PoLine l : plan.after()) {
            if (l.getId() == null) {
                lines.save(l);
            } else {
                PoLine target = stored.get(l.getId());
                target.setQty(l.getQty());
                target.setMakerName(l.getMakerName());
            }
        }
        if (c.getNewExpectedDate() != null) {
            po.setExpectedDate(c.getNewExpectedDate());
        }
        if (po.getApprovalStatus() != PoApproval.PENDING) {
            // 内容变了，升版并清除供应商确认/拒单状态。第一次承诺的交期不变，准时率仍按它算
            po.revise(time.now());
        }
        if (plan.after().stream().allMatch(l -> l.remaining().signum() == 0)) {
            po.setStatus(PoStatus.RECEIVED);
        }
        orders.save(po);
        c.setStatus(PoChangeStatus.APPLIED);
        c.setRevisionNo(po.getRevisionNo());
        changes.save(c);
    }

    /** 已发送货通知还没收的数量。 */
    private Map<Long, BigDecimal> notified(Long poId) {
        List<Long> open = shipments.findIdsByPoIdAndStatus(poId, ShipmentStatus.OPEN);
        if (open.isEmpty()) {
            return Map.of();
        }
        return shipmentLines.findByShipmentIdInOrderById(open).stream()
                .collect(Collectors.toMap(PoShipmentLine::getPoLineId, PoShipmentLine::getQty, BigDecimal::add));
    }

    private static PoLine copy(PoLine l) {
        PoLine c = new PoLine();
        c.setId(l.getId());
        c.setPoId(l.getPoId());
        c.setLineNo(l.getLineNo());
        c.setItemId(l.getItemId());
        c.setQty(l.getQty());
        c.setReceivedQty(l.getReceivedQty());
        c.setUnitPrice(l.getUnitPrice());
        c.setTaxRate(l.getTaxRate());
        c.setMakerName(l.getMakerName());
        c.setAddedOn(l.getAddedOn());
        return c;
    }

    private List<ChangeView> views(List<PoChange> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, PurchaseOrder> pos = orders.findAllById(list.stream().map(PoChange::getPoId).distinct().toList()).stream()
                .collect(Collectors.toMap(PurchaseOrder::getId, Function.identity()));
        Map<Long, List<PoChangeLine>> byChange = revisions.linesOf(list);
        boolean price = PriceAccess.allowed();
        return list.stream().map(c -> {
            PurchaseOrder po = pos.get(c.getPoId());
            return new ChangeView(c.getId(), po.getId(), po.getPoNo(), lookup.partner(po.getSupplierId()).getName(), c.getStatus(),
                    c.getStatus().getLabel(), c.getReason(), c.getRequestedBy(), c.getRequestedAt(), c.getDecidedBy(), c.getDecidedAt(),
                    c.getDecisionNote(), c.getRevisionNo(), c.getOldExpectedDate(), c.getNewExpectedDate(), byChange.getOrDefault(c.getId(), List.of()).stream().map(l -> {
                        Item i = lookup.item(l.getItemId());
                        return new LineView(i.getCode(), i.getName(), i.getUnit(), l.getOldQty(), l.getQty(), price ? l.getUnitPrice() : null, l.getOldMakerName(), l.getMakerName());
                    }).toList());
        }).toList();
    }
}
