package com.cosmetic.scm.storage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.StockCheckResult;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.StockCheckRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;

import lombok.RequiredArgsConstructor;

/** 在库检查的现状核对，只依赖仓库接口：在库检查页、总览、GMP 自查第 20 项共用。受托厂寄存仓不算（放的是物料，由受托厂保管）。 */
@Component
@RequiredArgsConstructor
public class StockCheckFacts {

    private final StockCheckRepository checks;
    private final StockCheckLineRepository lines;
    private final StockRepository stocks;
    private final BatchRepository batches;
    private final DeviationRepository deviations;
    private final MasterLookup lookup;

    @Value("${scm.storage-env.stock-check-interval-months:3}")
    private int intervalMonths;

    /** 一个仓库里在库的一个成品批次。 */
    public record InStock(Batch batch, Item item, BigDecimal qty) {
    }

    /** 一个仓库的检查现状。lastChecked 没检查过时为空；没有在库成品的仓库不列。 */
    public record WarehouseState(Long warehouseId, String warehouseName, String kindLabel, int batchCount, LocalDate lastChecked, LocalDate nextDue, boolean due) {
    }

    /** 自查第 20 项的在库检查部分。 */
    public record Check(boolean warn, String summary, List<String> details) {
    }

    public int intervalMonths() {
        return intervalMonths;
    }

    public List<WarehouseState> states(LocalDate asOf) {
        Map<Long, Item> items = lookup.itemMap();
        // 在库的只看成品；先按物料类型过滤再读批次，物料批次可能有几万个
        Map<Long, List<Stock>> byWarehouse = stocks.findByQtyGreaterThan(BigDecimal.ZERO).stream()
                .filter(s -> isFg(items.get(s.getItemId()))).collect(Collectors.groupingBy(Stock::getWarehouseId));
        Map<Long, Batch> bm = batchMap(byWarehouse.values().stream().flatMap(List::stream).map(Stock::getBatchId).collect(Collectors.toSet()));
        Map<Long, LocalDate> last = new HashMap<>();
        checks.lastChecked(asOf).forEach(r -> last.put((Long) r[0], (LocalDate) r[1]));
        List<WarehouseState> out = new ArrayList<>();
        for (Warehouse w : lookup.warehouseMap().values()) {
            if (w.getKind() == WarehouseKind.OEM || !byWarehouse.containsKey(w.getId())) {
                continue;
            }
            List<LocalDate> in = byWarehouse.get(w.getId()).stream().map(s -> bm.get(s.getBatchId()).getCreatedAt().toLocalDate()).filter(d -> !d.isAfter(asOf)).toList();
            if (in.isEmpty()) {
                continue;
            }
            LocalDate l = last.get(w.getId());
            LocalDate next = StockCheckRule.nextDue(l, in.stream().min(Comparator.naturalOrder()).orElseThrow(), intervalMonths);
            out.add(new WarehouseState(w.getId(), w.getName(), w.getKind().getLabel(), in.size(), l, next, StockCheckRule.due(next, asOf)));
        }
        out.sort(Comparator.comparing(WarehouseState::nextDue).thenComparing(WarehouseState::warehouseName));
        return out;
    }

    /** 这个仓库现在在库的成品批次，按有效期从近到远。 */
    public List<InStock> inStock(Long warehouseId) {
        return inStock(warehouseId, com.cosmetic.scm.domain.StockCheckScope.FG);
    }

    /** 这个仓库按检查范围（成品 / 原包材与半成品 / 全部）在库批次，按有效期从近到远。 */
    public List<InStock> inStock(Long warehouseId, com.cosmetic.scm.domain.StockCheckScope scope) {
        com.cosmetic.scm.domain.StockCheckScope sc = scope == null ? com.cosmetic.scm.domain.StockCheckScope.FG : scope;
        Map<Long, Item> items = lookup.itemMap();
        List<Stock> list = stocks.findByWarehouseIdAndQtyGreaterThan(warehouseId, BigDecimal.ZERO).stream()
                .filter(s -> matchesScope(items.get(s.getItemId()), sc)).toList();
        Map<Long, Batch> bm = batchMap(list.stream().map(Stock::getBatchId).collect(Collectors.toSet()));
        return list.stream().map(s -> new InStock(bm.get(s.getBatchId()), items.get(s.getItemId()), s.getQty()))
                .sorted(Comparator.comparing((InStock s) -> s.batch().getExpDate(), Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(s -> s.batch().getBatchNo())).toList();
    }

    static boolean matchesScope(Item i, com.cosmetic.scm.domain.StockCheckScope scope) {
        if (i == null) return false;
        return switch (scope) {
            case FG -> i.getItemType() == ItemType.FG;
            case MATERIAL -> i.getItemType() == ItemType.RM || i.getItemType() == ItemType.PK || i.getItemType() == ItemType.SF;
            case ALL -> true;
        };
    }

    /** 查出异常、偏差还没关，批次仍是已放行状态而且还有库存的（还能出库）。 */
    public List<Batch> abnormalStillReleased() {
        Set<Long> ids = lines.findByResultAndDeviationStatus(StockCheckResult.ABNORMAL, CaseStatus.OPEN).stream().map(StockCheckLine::getBatchId).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return List.of();
        }
        Set<Long> on = stocks.findByBatchIdIn(ids).stream().filter(s -> s.getQty().signum() > 0).map(Stock::getBatchId).collect(Collectors.toSet());
        return batches.findAllById(on).stream().filter(b -> b.getStatus() == com.cosmetic.scm.domain.BatchStatus.RELEASED)
                .sorted(Comparator.comparing(Batch::getBatchNo)).toList();
    }

    public Check check(LocalDate from, LocalDate to, LocalDate today) {
        LocalDate asOf = to.isAfter(today) ? today : to;
        List<String> details = new ArrayList<>();
        // 当天到期的给一天时间，过了才算逾期
        List<WarehouseState> late = states(asOf).stream().filter(s -> s.nextDue().isBefore(asOf)).toList();
        late.forEach(s -> details.add(s.warehouseName() + "：在库成品检查应在 " + s.nextDue() + " 前做，"
                + (s.lastChecked() == null ? "还没有检查记录" : "最近一次是 " + s.lastChecked())));
        List<StockCheckLine> bad = lines.findProblems(from, to);
        Map<Long, Batch> bm = batchMap(bad.stream().map(StockCheckLine::getBatchId).collect(Collectors.toSet()));
        Map<Long, Deviation> dm = deviations.findAllById(bad.stream().map(StockCheckLine::getDeviationId).filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Deviation::getId, Function.identity()));
        int open = 0;
        for (StockCheckLine l : bad) {
            Deviation d = l.getDeviationId() == null ? null : dm.get(l.getDeviationId());
            boolean isOpen = d != null && d.getStatus() == CaseStatus.OPEN;
            open += isOpen ? 1 : 0;
            details.add(bm.get(l.getBatchId()).getBatchNo() + "：在库检查" + l.getResult().getLabel() + "，" + l.getNote()
                    + (d == null ? "" : "，偏差 " + d.getDeviationNo() + (isOpen ? " 还没关闭" : " 已关闭")));
        }
        long count = checks.countByVoidedFalseAndCheckedOnBetween(from, to);
        String summary = "在库成品检查（每 " + intervalMonths + " 个月一次）：期间内检查 " + count + " 次" + (bad.isEmpty() ? "" : "，查出异常或过期 " + bad.size() + " 批次")
                + (late.isEmpty() ? "" : "，期间结束时 " + late.size() + " 个仓库逾期没有检查") + "。";
        return new Check(!late.isEmpty() || open > 0, summary, details);
    }

    static boolean isFg(Item i) {
        return i != null && i.getItemType() == ItemType.FG;
    }

    Map<Long, Batch> batchMap(Set<Long> ids) {
        return ids.isEmpty() ? Map.of() : batches.findAllById(ids).stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
    }
}
