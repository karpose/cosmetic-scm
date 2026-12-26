package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.PrepaymentStatus;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.purchase.PoLine;
import com.cosmetic.scm.purchase.PoLineRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.supplierreturn.SupplierReturn;
import com.cosmetic.scm.supplierreturn.SupplierReturnRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 预付款对应的采购单、委托单：多少钱、还能不能付预付款、有没有做完。只读，只依赖仓库接口。 */
@Component
@RequiredArgsConstructor
class PrepaymentOrders {

    private static final List<PoStatus> PO_OPEN = List.of(PoStatus.OPEN, PoStatus.PARTIAL);
    private static final List<MoStatus> MO_OPEN = List.of(MoStatus.PLANNED, MoStatus.ISSUED);

    private final PurchaseOrderRepository orders;
    private final PoLineRepository poLines;
    private final MfgOrderRepository mfgOrders;
    private final BatchRepository batches;
    private final SupplierStatementLineRepository lines;
    private final SupplierStatementRepository statements;
    private final SupplierPrepaymentRepository prepayments;
    private final SupplierReturnRepository returns;
    private final MasterLookup lookup;

    /** amount 为空是单价或加工费没录全。blocked 是现在不能付预付款的原因，能付的为空。 */
    record Order(Long poId, Long moId, Long partnerId, String no, String statusLabel, String goods, BigDecimal amount, String blocked) {
        String key() {
            return SupplierPrepayment.orderKey(poId, moId);
        }
    }

    /** 这家单位还能付预付款的单子：没收齐的采购单，或没完工的委托单。 */
    List<Order> open(Long partnerId, boolean factory) {
        return factory ? mfgOrders.findByFactoryIdAndMoTypeAndStatusIn(partnerId, MoType.OEM, MO_OPEN).stream().map(this::of).toList()
                : ofPos(orders.findBySupplierIdAndStatusInOrderById(partnerId, PO_OPEN));
    }

    Order of(PurchaseOrder po) {
        return ofPos(List.of(po)).get(0);
    }

    Order of(MfgOrder mo) {
        String no = mo.getMoNo();
        BigDecimal fee = mo.getProcessingUnitFee();
        String blocked = !MO_OPEN.contains(mo.getStatus()) ? no + " " + mo.getStatus().getLabel() + "，按对账单结算，不用再付预付款"
                : mo.getApprovalStatus() == PoApproval.PENDING ? no + " 还没批准，批准后再申请预付款"
                : fee == null || fee.signum() == 0 ? no + " 还没录加工费，请先录入再申请预付款" : null;
        return new Order(null, mo.getId(), mo.getFactoryId(), no, mo.getStatus().getLabel(), lookup.item(mo.getFgItemId()).getName(),
                fee == null ? null : fee.multiply(mo.getPlannedQty()).setScale(2, RoundingMode.HALF_UP), blocked);
    }

    /** 这些预付款对应的单子，按 {@link SupplierPrepayment#orderKey()} 取。 */
    Map<String, Order> of(Collection<SupplierPrepayment> list) {
        Map<String, Order> out = new HashMap<>();
        ofPos(orders.findAllById(list.stream().map(SupplierPrepayment::getPoId).filter(Objects::nonNull).distinct().toList())).forEach(o -> out.put(o.key(), o));
        mfgOrders.findAllById(list.stream().map(SupplierPrepayment::getMoId).filter(Objects::nonNull).distinct().toList()).stream().map(this::of).forEach(o -> out.put(o.key(), o));
        return out;
    }

    private List<Order> ofPos(List<PurchaseOrder> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<PoLine>> byPo = poLines.findByPoIdIn(list.stream().map(PurchaseOrder::getId).toList()).stream().collect(Collectors.groupingBy(PoLine::getPoId));
        Map<Long, Item> items = lookup.itemMap();
        return list.stream().map(po -> {
            List<PoLine> own = byPo.getOrDefault(po.getId(), List.of());
            boolean priced = own.stream().allMatch(l -> l.getUnitPrice() != null);
            BigDecimal amount = !priced ? null : own.stream().map(l -> l.getQty().multiply(l.getUnitPrice()).setScale(2, RoundingMode.HALF_UP)).reduce(BigDecimal.ZERO, BigDecimal::add);
            String no = po.getPoNo();
            String blocked = !PO_OPEN.contains(po.getStatus()) ? no + " " + po.getStatus().getLabel() + "，按对账单结算，不用再付预付款"
                    : po.getApprovalStatus() == PoApproval.PENDING ? no + " 还没批准，批准后再申请预付款"
                    : !priced ? no + " 有物料还没录单价，请先录全再申请预付款" : null;
            return new Order(po.getId(), null, po.getSupplierId(), no, po.getStatus().getLabel(),
                    own.stream().map(l -> items.get(l.getItemId()).getName()).distinct().collect(Collectors.joining("、")), amount, blocked);
        }).toList();
    }

    /** 每张单没作废的预付款合计，退回的不算。 */
    Map<String, BigDecimal> committed(Collection<Order> list) {
        Map<String, BigDecimal> out = new HashMap<>();
        List<Long> pos = list.stream().map(Order::poId).filter(Objects::nonNull).toList();
        List<Long> mos = list.stream().map(Order::moId).filter(Objects::nonNull).toList();
        if (!pos.isEmpty()) {
            prepayments.findByPoIdInAndStatusNot(pos, PrepaymentStatus.CANCELLED).forEach(p -> out.merge(p.orderKey(), p.getAmount().subtract(p.getRefundedAmount()), BigDecimal::add));
        }
        if (!mos.isEmpty()) {
            prepayments.findByMoIdInAndStatusNot(mos, PrepaymentStatus.CANCELLED).forEach(p -> out.merge(p.orderKey(), p.getAmount().subtract(p.getRefundedAmount()), BigDecimal::add));
        }
        return out;
    }

    /**
     * 单子已经结束、货款也都结算过，却还有余额的预付款：没有货款可抵了，要抵到别的对账单或让对方退回。
     * 还有批次没结算、对账单没审批或换货没到的先不提醒。
     */
    Set<Long> leftOver(Collection<SupplierPrepayment> withBalance) {
        List<SupplierPrepayment> list = withBalance.stream().filter(p -> p.balance().signum() > 0).toList();
        if (list.isEmpty()) {
            return Set.of();
        }
        Map<String, Order> byKey = of(list);
        Map<Long, PoStatus> poStatus = orders.findAllById(list.stream().map(SupplierPrepayment::getPoId).filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(PurchaseOrder::getId, PurchaseOrder::getStatus));
        Map<Long, MoStatus> moStatus = mfgOrders.findAllById(list.stream().map(SupplierPrepayment::getMoId).filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, MfgOrder::getStatus));
        List<SupplierPrepayment> ended = list.stream().filter(p -> p.getPoId() != null ? !PO_OPEN.contains(poStatus.get(p.getPoId())) : !MO_OPEN.contains(moStatus.get(p.getMoId()))).toList();
        if (ended.isEmpty()) {
            return Set.of();
        }
        Set<String> waiting = unsettled(ended.stream().map(p -> byKey.get(p.orderKey()).no()).collect(Collectors.toSet()));
        return ended.stream().filter(p -> !waiting.contains(byKey.get(p.orderKey()).no())).map(SupplierPrepayment::getId).collect(Collectors.toSet());
    }

    /** 这些单子里还有货款没定下来的。 */
    private Set<String> unsettled(Set<String> orderNos) {
        List<Batch> made = batches.findBySourceNoIn(orderNos);
        if (made.isEmpty()) {
            return Set.of();
        }
        List<Long> ids = made.stream().map(Batch::getId).toList();
        Map<Long, Long> statementOf = lines.billedLines(ids, StatementStatus.CANCELLED).stream()
                .collect(Collectors.toMap(SupplierStatementLine::getBatchId, SupplierStatementLine::getStatementId, (a, b) -> b));
        Set<Long> approved = statements.findAllById(new HashSet<>(statementOf.values())).stream()
                .filter(s -> s.getStatus() == StatementStatus.APPROVED || s.getStatus() == StatementStatus.PAID).map(SupplierStatement::getId).collect(Collectors.toSet());
        Map<Long, List<SupplierReturn>> back = returns.findByBatchIdInAndStatus(ids, SupplierReturnStatus.DONE).stream().collect(Collectors.groupingBy(SupplierReturn::getBatchId));
        return made.stream().filter(b -> {
            List<SupplierReturn> rs = back.getOrDefault(b.getId(), List.of());
            if (rs.stream().anyMatch(SupplierReturn::awaitingReplacement)) {
                return true;
            }
            Long st = statementOf.get(b.getId());
            if (st != null) {
                return !approved.contains(st);
            }
            BigDecimal kept = b.getQtyIn().subtract(rs.stream().map(SupplierReturn::getQty).reduce(BigDecimal.ZERO, BigDecimal::add));
            return b.getStatus() != BatchStatus.REJECTED && kept.signum() > 0;
        }).map(Batch::getSourceNo).collect(Collectors.toSet());
    }
}
