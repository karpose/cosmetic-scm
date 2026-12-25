package com.cosmetic.scm.settlement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ChargeKind;
import com.cosmetic.scm.domain.ChargeStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.MoOutput;
import com.cosmetic.scm.production.MoOutputRepository;
import com.cosmetic.scm.supplierreturn.SupplierReturn;
import com.cosmetic.scm.supplierreturn.SupplierReturnRepository;

import org.springframework.stereotype.Component;

/**
 * 成品批次的加工费结没结算过，连返工一起看：一批货的加工费只付一次，返工出来的批次算原批次的。
 * 只读，只依赖仓库接口，对账单和扣款共用。
 */
@Component
@RequiredArgsConstructor
class FgBilling {

    private final SupplierStatementLineRepository lines;
    private final OemChargeRepository charges;
    private final MfgOrderRepository orders;
    private final MoOutputRepository outputs;
    private final BatchRepository batches;
    private final StockRepository stocks;
    private final SupplierReturnRepository returns;

    /** 每批结算加工费的那一行：自己结算过的取自己的，没有的往前找返工前的批次。没结算过的不在结果里。 */
    Map<Long, SupplierStatementLine> origins(Collection<Batch> list) {
        Map<Long, SupplierStatementLine> out = new HashMap<>();
        // 起点批次 → 现在查到哪一批
        Map<Long, Batch> at = list.stream().collect(Collectors.toMap(Batch::getId, b -> b, (a, b) -> a));
        while (!at.isEmpty()) {
            Map<Long, SupplierStatementLine> billed = lines.billedLines(at.values().stream().map(Batch::getId).distinct().toList(), StatementStatus.CANCELLED).stream()
                    .collect(Collectors.toMap(SupplierStatementLine::getBatchId, l -> l, (a, b) -> a));
            at.forEach((start, b) -> {
                if (billed.containsKey(b.getId())) {
                    out.put(start, billed.get(b.getId()));
                }
            });
            at.keySet().removeAll(out.keySet());
            if (at.isEmpty()) {
                break;
            }
            Map<String, Long> from = orders.findByMoNoIn(at.values().stream().map(Batch::getSourceNo).distinct().toList()).stream()
                    .filter(MfgOrder::rework).collect(Collectors.toMap(MfgOrder::getMoNo, MfgOrder::getReworkOfBatchId));
            Map<Long, Batch> parents = new HashMap<>();
            if (!from.isEmpty()) {
                batches.findAllById(Set.copyOf(from.values())).forEach(b -> parents.put(b.getId(), b));
            }
            Map<Long, Batch> next = new HashMap<>();
            at.forEach((start, b) -> {
                Batch parent = parents.get(from.get(b.getSourceNo()));
                if (parent != null) {
                    next.put(start, parent);
                }
            });
            at = next;
        }
        return out;
    }

    /** 这一行结算过的加工费还有多少能冲减：减去这批和返工出来的批次已经退货冲减的、没作废的加工费扣款。 */
    BigDecimal remaining(SupplierStatementLine origin) {
        Set<Long> family = family(origin.getBatchId());
        BigDecimal credited = lines.creditLines(family, StatementStatus.CANCELLED).stream().map(SupplierStatementLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal charged = charges.findByBatchIdInAndKindAndStatusNot(family, ChargeKind.FEE, ChargeStatus.CANCELLED).stream()
                .map(OemCharge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return origin.getAmount().add(credited).subtract(charged).max(BigDecimal.ZERO);
    }

    /** 这批和从它返工出来的各批。 */
    private Set<Long> family(Long batchId) {
        Set<Long> all = new HashSet<>(Set.of(batchId));
        List<Long> level = List.of(batchId);
        while (!level.isEmpty()) {
            List<Long> moIds = orders.findByReworkOfBatchIdInAndStatusInOrderById(level, List.of(MoStatus.ISSUED, MoStatus.COMPLETED)).stream().map(MfgOrder::getId).toList();
            level = moIds.isEmpty() ? List.of() : outputs.findByMoIdInOrderByMoIdAscSeqNoAsc(moIds).stream().map(MoOutput::getBatchId).filter(all::add).toList();
        }
        return all;
    }

    /** 不合格批次里已经处置完的：没有库存和待签批的退供，退了供应商或受托厂，或者返工出来的都已放行或处置完。 */
    Set<Long> disposed(Collection<Batch> held) {
        if (held.isEmpty()) {
            return Set.of();
        }
        List<Long> ids = held.stream().map(Batch::getId).toList();
        Set<Long> open = new HashSet<>();
        returns.findByBatchIdInAndStatus(ids, SupplierReturnStatus.PENDING).forEach(r -> open.add(r.getBatchId()));
        stocks.findByBatchIdIn(ids).stream().filter(s -> s.getQty().signum() > 0).forEach(s -> open.add(s.getBatchId()));
        Set<Long> out = returns.findByBatchIdInAndStatus(ids, SupplierReturnStatus.DONE).stream().map(SupplierReturn::getBatchId).collect(Collectors.toCollection(HashSet::new));
        Map<Long, List<MfgOrder>> reworks = orders.findByReworkOfBatchIdInAndStatusInOrderById(ids, List.of(MoStatus.PLANNED, MoStatus.ISSUED, MoStatus.COMPLETED)).stream()
                .collect(Collectors.groupingBy(MfgOrder::getReworkOfBatchId));
        Map<Long, List<Batch>> results = new HashMap<>();
        reworks.forEach((id, mos) -> {
            if (mos.stream().anyMatch(m -> m.getStatus() != MoStatus.COMPLETED)) {
                open.add(id);
            } else {
                out.add(id);
                results.put(id, batches.findAllById(outputs.findByMoIdInOrderByMoIdAscSeqNoAsc(mos.stream().map(MfgOrder::getId).toList()).stream().map(MoOutput::getBatchId).toList()));
            }
        });
        List<Batch> again = new ArrayList<>();
        results.values().forEach(l -> l.stream().filter(b -> b.getStatus() != BatchStatus.RELEASED).forEach(again::add));
        Set<Long> fine = disposed(again);
        results.forEach((id, l) -> {
            if (l.stream().anyMatch(b -> b.getStatus() != BatchStatus.RELEASED && !fine.contains(b.getId()))) {
                open.add(id);
            }
        });
        out.removeAll(open);
        return out;
    }
}
