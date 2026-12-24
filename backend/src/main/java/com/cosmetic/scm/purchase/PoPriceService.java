package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.domain.rules.PoApprovalRule;
import com.cosmetic.scm.domain.rules.PriceRaiseRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.purchase.PoPriceReferences.Reference;
import com.cosmetic.scm.purchase.PurchaseService.LinePriceReq;
import com.cosmetic.scm.purchase.PurchaseService.PoView;
import com.cosmetic.scm.purchase.PurchaseService.SetPriceReq;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.settlement.SupplierStatementLineRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 采购单的单价。改已有单价要写原因；改高到超过定标价（没有定标的看下单日的协议价）时先存成申请，
 * 由另一个人输入密码签批后才写到采购单上，否则定标人签批过的价格可以被一个人改掉。
 * 整张单累计多付的金额没超过免签额度（PurchaseRule，默认不免签）的不用签批。改价后金额跨过审批线的也要签批。
 */
@Service
@RequiredArgsConstructor
public class PoPriceService {

    private final PurchaseOrderRepository orders;
    private final PoLineRepository lines;
    private final PoPriceChangeRepository changes;
    private final PoPriceChangeLineRepository changeLines;
    private final PoPriceReferences prices;
    private final PoApprovals approvals;
    private final PoChangeRepository poChanges;
    private final SupplierStatementLineRepository statementLines;
    private final PurchaseService purchase;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final CurrentUser currentUser;
    private final AuditService audit;
    private final TimeProvider time;

    /** approve=false 是退回，要写说明；申请人自己退回就是撤回。 */
    public record DecideReq(@NotNull(message = "请选择同意或退回") Boolean approve,
                            @Size(max = 300) String note,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ChangeLineView(Long poLineId, String itemCode, String itemName, String unit, BigDecimal qty,
                                 BigDecimal oldPrice, BigDecimal unitPrice, BigDecimal taxRate,
                                 BigDecimal referencePrice, String referenceLabel) {
    }

    public record ChangeView(Long id, Long poId, String poNo, String supplierName, String reason,
                             String requestedBy, LocalDateTime requestedAt, List<ChangeLineView> lines, boolean seniorOnly) {
    }

    /** change 不为空表示单价没有改，已提交等另一个人签批。 */
    public record SetPriceResult(PoView order, ChangeView change) {
    }

    @Transactional
    @LocksFirst
    public SetPriceResult setPrices(Long poId, SetPriceReq req) {
        PurchaseOrder po = lockEditable(poId);
        if (changes.existsByPoIdAndStatus(poId, PriceChangeStatus.PENDING)) {
            throw new BizException("采购单 " + po.getPoNo() + " 有待签批的改价申请，请先签批或退回");
        }
        if (poChanges.existsByPoIdAndStatus(poId, PoChangeStatus.PENDING)) {
            throw new BizException("采购单 " + po.getPoNo() + " 有待审批的变更，请先审批或撤回");
        }
        Map<Long, PoLine> lineMap = lineMap(poId);
        String reason = blankToNull(req.reason());
        List<LinePriceReq> changed = new ArrayList<>();
        Map<Long, Reference> references = new HashMap<>();
        Map<Long, BigDecimal> awards = prices.awards(poId);
        boolean raised = false;
        for (LinePriceReq r : req.lines()) {
            PoLine line = lineMap.get(r.poLineId());
            if (line == null) {
                throw new BizException("这一行不属于采购单 " + po.getPoNo());
            }
            if (references.containsKey(line.getId())) {
                throw new BizException("同一行重复填写了单价");
            }
            Reference ref = prices.of(po, line, awards);
            references.put(line.getId(), ref);
            if (same(line, r)) {
                continue;
            }
            requireNotBilled(line);
            if (line.getUnitPrice() != null && reason == null) {
                throw new BizException("修改已有单价要写明原因");
            }
            changed.add(r);
            // 从已经超过对照价的单价往下改，不用再签批
            if (ref.price() != null && r.unitPrice().compareTo(ref.price()) > 0
                    && (line.getUnitPrice() == null || r.unitPrice().compareTo(line.getUnitPrice()) > 0)) {
                raised = true;
            }
        }
        PurchaseRule rule = approvals.rule();
        // 待审批的采购单直接改，审批人批的是改完以后的单价
        if (po.getApprovalStatus() == PoApproval.PENDING) {
            if (!changed.isEmpty()) {
                audit.logMoney("修改待审批采购单的单价", po.getPoNo(), apply(lineMap, changed), reason);
                po.setEditedBy(currentUser.usernameOrSystem());
                List<String> reasons = approvals.reasons(po, List.copyOf(lineMap.values()), false);
                if (!reasons.isEmpty()) {
                    po.setApprovalReason(String.join("；", reasons));
                }
                orders.save(po);
            }
            return new SetPriceResult(purchase.get(poId), null);
        }
        if (amountNeedsApproval(rule, lineMap, changed, references)) {
            if (reason == null) {
                throw new BizException("改价后采购金额要审批，请写明原因");
            }
            return new SetPriceResult(purchase.get(poId), request(po, lineMap, changed, references, reason));
        }
        String free = "";
        if (raised) {
            if (reason == null) {
                throw new BizException("单价高于定标价或协议价，请写明原因");
            }
            List<PriceRaiseRule.Line> after = afterChange(po, lineMap, changed, awards);
            if (!PriceRaiseRule.withinFree(after, rule.getRaiseFreeMode(), rule.getRaiseFreeValue())) {
                return new SetPriceResult(purchase.get(poId), request(po, lineMap, changed, references, reason));
            }
            free = "；整张单比定标价或协议价累计多付 " + plain(PriceRaiseRule.excess(after)) + " 元，在免签额度内（" + PurchaseRuleService.text(rule) + "），没有另行签批";
        }
        if (!changed.isEmpty()) {
            audit.logMoney("修改采购单价", po.getPoNo(), apply(lineMap, changed) + free, reason);
            po.revise(time.now());
            orders.save(po);
        }
        return new SetPriceResult(purchase.get(poId), null);
    }

    /** 金额跨过审批线，或者达到审批线的单子上，没有基准价的行涨了价。有基准价的行看免签额度。 */
    private static boolean amountNeedsApproval(PurchaseRule rule, Map<Long, PoLine> lineMap, List<LinePriceReq> changed, Map<Long, Reference> references) {
        List<PoApprovalRule.Line> before = PoApprovals.amounts(List.copyOf(lineMap.values()));
        List<PoApprovalRule.Line> after = amountsAfter(lineMap, changed);
        if (PoApprovalRule.crossesLine(before, after, rule.getApproveFrom(), rule.getSeniorFrom())) {
            return true;
        }
        boolean freeRaise = changed.stream().anyMatch(r -> references.get(r.poLineId()).price() == null
                && (lineMap.get(r.poLineId()).getUnitPrice() == null || r.unitPrice().compareTo(lineMap.get(r.poLineId()).getUnitPrice()) > 0));
        return freeRaise && PoApprovalRule.increaseNeedsApproval(before, after, rule.getApproveFrom(), rule.getSeniorFrom());
    }

    private static List<PoApprovalRule.Line> amountsAfter(Map<Long, PoLine> lineMap, List<LinePriceReq> changed) {
        Map<Long, BigDecimal> wanted = changed.stream().collect(Collectors.toMap(LinePriceReq::poLineId, LinePriceReq::unitPrice));
        return lineMap.values().stream().map(l -> new PoApprovalRule.Line(l.getQty(), wanted.getOrDefault(l.getId(), l.getUnitPrice()))).toList();
    }

    /** 整张单改完以后的单价和基准价，没改的行也算进去。 */
    private List<PriceRaiseRule.Line> afterChange(PurchaseOrder po, Map<Long, PoLine> lineMap, List<LinePriceReq> changed, Map<Long, BigDecimal> awards) {
        Map<Long, BigDecimal> wanted = changed.stream().collect(Collectors.toMap(LinePriceReq::poLineId, LinePriceReq::unitPrice));
        return lineMap.values().stream().map(l -> new PriceRaiseRule.Line(l.getQty(),
                wanted.getOrDefault(l.getId(), l.getUnitPrice()), prices.of(po, l, awards).price())).toList();
    }

    @Transactional(readOnly = true)
    public List<ChangeView> pending() {
        return views(changes.findByStatusOrderById(PriceChangeStatus.PENDING));
    }

    @Transactional
    public PoView decide(Long changeId, DecideReq req) {
        Long poId = changes.findPoIdById(changeId).orElseThrow(() -> BizException.notFound("改价申请"));
        PurchaseOrder po = orders.lockById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        PoPriceChange c = changes.findById(changeId).orElseThrow(() -> BizException.notFound("改价申请"));
        if (c.getStatus() != PriceChangeStatus.PENDING) {
            throw new BizException("这份改价申请" + c.getStatus().getLabel() + "，不能重复签批");
        }
        AppUser signer = signature.verify(req.password());
        boolean own = signer.getUsername().equals(c.getRequestedBy());
        String note = blankToNull(req.note());
        String detail;
        if (req.approve()) {
            if (own) {
                throw new BizException("签批人不能是申请人，请由另一位有采购价格权限的同事签批");
            }
            requireEditable(po);
            Map<Long, PoLine> lineMap = lineMap(poId);
            List<LinePriceReq> wanted = changeLines.findByChangeIdInOrderById(List.of(changeId)).stream()
                    .map(l -> new LinePriceReq(l.getPoLineId(), l.getUnitPrice(), l.getTaxRate())).toList();
            wanted.forEach(l -> requireNotBilled(lineMap.get(l.poLineId())));
            PurchaseRule rule = approvals.rule();
            if (PoApprovalRule.byAmount(amountsAfter(lineMap, wanted), rule.getApproveFrom(), rule.getSeniorFrom()) == PoApprovalRule.Level.SENIOR) {
                PoApprovals.requireSigner(signer, PoApprovalRule.Level.SENIOR);
            }
            detail = apply(lineMap, wanted);
            po.revise(time.now());
            orders.save(po);
            c.setStatus(PriceChangeStatus.APPROVED);
        } else {
            if (note == null) {
                throw new BizException("退回时请写明原因");
            }
            detail = "单价没有改";
            c.setStatus(PriceChangeStatus.REJECTED);
        }
        c.setDecidedBy(signer.getUsername());
        c.setDecidedAt(time.now());
        c.setDecisionNote(note);
        changes.save(c);
        audit.logMoney(req.approve() ? "签批采购改价" : own ? "撤回采购改价申请" : "退回采购改价申请", po.getPoNo(),
                detail + "，申请人 " + c.getRequestedBy() + "，申请原因：" + c.getReason(), note);
        return purchase.get(poId);
    }

    private ChangeView request(PurchaseOrder po, Map<Long, PoLine> lineMap, List<LinePriceReq> changed,
                               Map<Long, Reference> references, String reason) {
        PoPriceChange c = new PoPriceChange();
        c.setPoId(po.getId());
        c.setStatus(PriceChangeStatus.PENDING);
        c.setReason(reason);
        c.setRequestedBy(currentUser.usernameOrSystem());
        c.setRequestedAt(time.now());
        changes.save(c);
        List<String> detail = new ArrayList<>();
        for (LinePriceReq r : changed) {
            PoLine line = lineMap.get(r.poLineId());
            Reference ref = references.get(line.getId());
            PoPriceChangeLine l = new PoPriceChangeLine();
            l.setChangeId(c.getId());
            l.setPoLineId(line.getId());
            l.setOldPrice(line.getUnitPrice());
            l.setOldTaxRate(line.getTaxRate());
            l.setUnitPrice(r.unitPrice());
            l.setTaxRate(r.taxRate());
            l.setReferencePrice(ref.price());
            l.setReferenceType(ref.type());
            changeLines.save(l);
            detail.add(describe(line, r) + (ref.price() == null ? "" : "，" + label(ref.type()) + " " + plain(ref.price())));
        }
        audit.logMoney("申请采购改价", po.getPoNo(), String.join("；", detail), reason);
        return views(List.of(c)).get(0);
    }

    /** 写到采购单上，返回改了什么。 */
    private String apply(Map<Long, PoLine> lineMap, List<LinePriceReq> changed) {
        List<String> detail = new ArrayList<>();
        for (LinePriceReq r : changed) {
            PoLine line = lineMap.get(r.poLineId());
            detail.add(describe(line, r));
            line.setUnitPrice(r.unitPrice());
            line.setTaxRate(r.taxRate());
            lines.save(line);
        }
        return String.join("，", detail);
    }

    private String describe(PoLine line, LinePriceReq r) {
        String before = line.getUnitPrice() == null ? "未录入"
                : plain(line.getUnitPrice()) + "（税率 " + plain(line.getTaxRate() == null ? BigDecimal.ZERO : line.getTaxRate()) + "%）";
        return lookup.item(line.getItemId()).getName() + " " + before + " 改为 " + plain(r.unitPrice()) + "（税率 " + plain(r.taxRate()) + "%）";
    }

    private PurchaseOrder lockEditable(Long poId) {
        PurchaseOrder po = orders.lockById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        requireEditable(po);
        return po;
    }

    private static void requireEditable(PurchaseOrder po) {
        if (po.getStatus() == PoStatus.CANCELLED) {
            throw new BizException("采购单 " + po.getPoNo() + " 已取消");
        }
    }

    private void requireNotBilled(PoLine line) {
        if (statementLines.countBilled(line.getId(), StatementStatus.CANCELLED) > 0) {
            throw new BizException(lookup.item(line.getItemId()).getName() + " 已进了对账单，不能改单价。要改请先作废对账单");
        }
    }

    private Map<Long, PoLine> lineMap(Long poId) {
        return lines.findByPoIdOrderByLineNo(poId).stream().collect(Collectors.toMap(PoLine::getId, l -> l));
    }

    private List<ChangeView> views(List<PoPriceChange> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, PurchaseOrder> pos = orders.findAllById(list.stream().map(PoPriceChange::getPoId).toList()).stream()
                .collect(Collectors.toMap(PurchaseOrder::getId, p -> p));
        Map<Long, List<PoPriceChangeLine>> byChange = changeLines.findByChangeIdInOrderById(list.stream().map(PoPriceChange::getId).toList())
                .stream().collect(Collectors.groupingBy(PoPriceChangeLine::getChangeId));
        Map<Long, PoLine> poLines = lines.findByPoIdIn(pos.keySet()).stream().collect(Collectors.toMap(PoLine::getId, l -> l));
        PurchaseRule rule = approvals.rule();
        Map<Long, Item> items = lookup.itemMap();
        return list.stream().map(c -> {
            PurchaseOrder po = pos.get(c.getPoId());
            Map<Long, PoLine> own = poLines.values().stream().filter(l -> l.getPoId().equals(po.getId())).collect(Collectors.toMap(PoLine::getId, l -> l));
            boolean senior = PoApprovalRule.byAmount(amountsAfter(own, byChange.getOrDefault(c.getId(), List.of()).stream()
                    .map(l -> new LinePriceReq(l.getPoLineId(), l.getUnitPrice(), l.getTaxRate())).toList()),
                    rule.getApproveFrom(), rule.getSeniorFrom()) == PoApprovalRule.Level.SENIOR;
            return new ChangeView(c.getId(), po.getId(), po.getPoNo(), lookup.partner(po.getSupplierId()).getName(), c.getReason(),
                    c.getRequestedBy(), c.getRequestedAt(), byChange.getOrDefault(c.getId(), List.of()).stream().map(l -> {
                        PoLine line = poLines.get(l.getPoLineId());
                        Item i = items.get(line.getItemId());
                        return new ChangeLineView(line.getId(), i.getCode(), i.getName(), i.getUnit(), line.getQty(), l.getOldPrice(),
                                l.getUnitPrice(), l.getTaxRate(), l.getReferencePrice(), label(l.getReferenceType()));
                    }).toList(), senior);
        }).toList();
    }

    private static boolean same(PoLine line, LinePriceReq r) {
        return line.getUnitPrice() != null && line.getUnitPrice().compareTo(r.unitPrice()) == 0
                && line.getTaxRate() != null && line.getTaxRate().compareTo(r.taxRate()) == 0;
    }

    private static String label(String type) {
        return type == null ? null : PoPriceChangeLine.AWARD.equals(type) ? "定标价" : "协议价";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
