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
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.domain.rules.PriceRaiseRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.purchase.PurchaseService.LinePriceReq;
import com.cosmetic.scm.purchase.PurchaseService.PoView;
import com.cosmetic.scm.purchase.PurchaseService.SetPriceReq;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.settlement.SupplierStatementLineRepository;
import com.cosmetic.scm.sourcing.RfqQuoteRepository;
import com.cosmetic.scm.sourcing.SupplierPriceRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 采购单的单价。改已有单价要写原因；改高到超过定标价（没有定标的看下单日的协议价）时先存成申请，
 * 由另一个人输入密码签批后才写到采购单上，否则定标人签批过的价格可以被一个人改掉。
 * 整张单累计多付的金额没超过免签额度（PurchaseRule，默认不免签）的不用签批。
 */
@Service
@RequiredArgsConstructor
public class PoPriceService {

    private final PurchaseOrderRepository orders;
    private final PoLineRepository lines;
    private final PoPriceChangeRepository changes;
    private final PoPriceChangeLineRepository changeLines;
    private final RfqQuoteRepository quotes;
    private final SupplierStatementLineRepository statementLines;
    private final SupplierPriceRepository supplierPrices;
    private final PurchaseRuleRepository rules;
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
                             String requestedBy, LocalDateTime requestedAt, List<ChangeLineView> lines) {
    }

    /** change 不为空表示单价没有改，已提交等另一个人签批。 */
    public record SetPriceResult(PoView order, ChangeView change) {
    }

    private record Reference(BigDecimal price, String type) {
    }

    @Transactional
    @LocksFirst
    public SetPriceResult setPrices(Long poId, SetPriceReq req) {
        PurchaseOrder po = lockEditable(poId);
        if (changes.existsByPoIdAndStatus(poId, PriceChangeStatus.PENDING)) {
            throw new BizException("采购单 " + po.getPoNo() + " 有待签批的改价申请，请先签批或退回");
        }
        Map<Long, PoLine> lineMap = lineMap(poId);
        String reason = blankToNull(req.reason());
        List<LinePriceReq> changed = new ArrayList<>();
        Map<Long, Reference> references = new HashMap<>();
        Map<Long, BigDecimal> awards = new HashMap<>();
        quotes.awardedPrices(poId).forEach(row -> awards.put((Long) row[0], (BigDecimal) row[1]));
        boolean raised = false;
        for (LinePriceReq r : req.lines()) {
            PoLine line = lineMap.get(r.poLineId());
            if (line == null) {
                throw new BizException("这一行不属于采购单 " + po.getPoNo());
            }
            if (references.containsKey(line.getId())) {
                throw new BizException("同一行重复填写了单价");
            }
            Reference ref = reference(po, line, awards);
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
        String free = "";
        if (raised) {
            if (reason == null) {
                throw new BizException("单价高于定标价或协议价，请写明原因");
            }
            PurchaseRule rule = rules.current();
            List<PriceRaiseRule.Line> after = afterChange(po, lineMap, changed, awards);
            if (!PriceRaiseRule.withinFree(after, rule.getRaiseFreeMode(), rule.getRaiseFreeValue())) {
                return new SetPriceResult(purchase.get(poId), request(po, lineMap, changed, references, reason));
            }
            free = "；整张单比定标价或协议价累计多付 " + plain(PriceRaiseRule.excess(after)) + " 元，在免签额度内（" + PurchaseRuleService.text(rule) + "），没有另行签批";
        }
        if (!changed.isEmpty()) {
            audit.logMoney("修改采购单价", po.getPoNo(), apply(lineMap, changed) + free, reason);
        }
        return new SetPriceResult(purchase.get(poId), null);
    }

    /** 有定标价的看定标价，没有的看下单日有效的协议价。 */
    private Reference reference(PurchaseOrder po, PoLine line, Map<Long, BigDecimal> awards) {
        if (awards.containsKey(line.getItemId())) {
            return new Reference(awards.get(line.getItemId()), PoPriceChangeLine.AWARD);
        }
        return supplierPrices.findBySupplierIdAndItemIdAndActiveTrueOrderByValidFromDescIdDesc(po.getSupplierId(), line.getItemId()).stream()
                .filter(p -> p.isEffectiveOn(po.getOrderDate())).findFirst()
                .map(p -> new Reference(p.getUnitPrice(), PoPriceChangeLine.CONTRACT)).orElse(new Reference(null, null));
    }

    /** 整张单改完以后的单价和基准价，没改的行也算进去。 */
    private List<PriceRaiseRule.Line> afterChange(PurchaseOrder po, Map<Long, PoLine> lineMap, List<LinePriceReq> changed, Map<Long, BigDecimal> awards) {
        Map<Long, BigDecimal> wanted = changed.stream().collect(Collectors.toMap(LinePriceReq::poLineId, LinePriceReq::unitPrice));
        return lineMap.values().stream().map(l -> new PriceRaiseRule.Line(l.getQty(),
                wanted.getOrDefault(l.getId(), l.getUnitPrice()), reference(po, l, awards).price())).toList();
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
            detail = apply(lineMap, wanted);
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
        Map<Long, PoLine> poLines = lines.findAllById(byChange.values().stream().flatMap(List::stream).map(PoPriceChangeLine::getPoLineId).toList())
                .stream().collect(Collectors.toMap(PoLine::getId, l -> l));
        Map<Long, Item> items = lookup.itemMap();
        return list.stream().map(c -> {
            PurchaseOrder po = pos.get(c.getPoId());
            return new ChangeView(c.getId(), po.getId(), po.getPoNo(), lookup.partner(po.getSupplierId()).getName(), c.getReason(),
                    c.getRequestedBy(), c.getRequestedAt(), byChange.getOrDefault(c.getId(), List.of()).stream().map(l -> {
                        PoLine line = poLines.get(l.getPoLineId());
                        Item i = items.get(line.getItemId());
                        return new ChangeLineView(line.getId(), i.getCode(), i.getName(), i.getUnit(), line.getQty(), l.getOldPrice(),
                                l.getUnitPrice(), l.getTaxRate(), l.getReferencePrice(), label(l.getReferenceType()));
                    }).toList());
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
