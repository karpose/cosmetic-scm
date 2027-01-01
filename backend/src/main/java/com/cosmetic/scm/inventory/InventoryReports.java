package com.cosmetic.scm.inventory;

import static com.cosmetic.scm.report.ReportTable.row;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.FormulaAccess;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 仓储台账导出报表：库存流水台账（stock-txns）、仓库收发存汇总（stock-summary）。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class InventoryReports {

    private final StockTxnRepository txns;
    private final StockRepository stocks;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Bean
    ReportDefinition stockTxnsExport() {
        return ReportDefinition.of("stock-txns", this::stockTxnsReport);
    }

    @Bean
    ReportDefinition stockSummaryExport() {
        return ReportDefinition.of("stock-summary", this::stockSummaryReport);
    }

    private ReportTable stockTxnsReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusMonths(1) : from;
        LocalDateTime start = f.atStartOfDay();
        LocalDateTime end = t.plusDays(1).atStartOfDay();
        List<StockTxn> list = txns.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByIdDesc(start, end);
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(StockTxn::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        boolean hideFormula = FormulaAccess.hidden();

        List<List<Object>> rows = new ArrayList<>();
        for (StockTxn tx : list) {
            Batch b = bm.get(tx.getBatchId());
            if (b == null) continue;
            Item item = im.get(b.getItemId());
            Warehouse wh = wm.get(tx.getWarehouseId());
            if (item == null || wh == null) continue;
            if (FormulaAccess.hidesStock(wh.getKind(), item.getItemType())) continue;
            Object delta = hideFormula && (tx.getTxnType() == TxnType.ISSUE || tx.getTxnType() == TxnType.ISSUE_BACK)
                    ? "—" : tx.getQtyDelta();
            rows.add(row(tx.getCreatedAt(), wh.getCode(), wh.getName(), item.getCode(), item.getName(),
                    item.getItemType().getLabel(), b.getBatchNo(), tx.getTxnType().getLabel(), delta,
                    item.getUnit(), tx.getRefNo(), tx.getOperator()));
        }
        return new ReportTable("库存流水台账",
                List.of("变动时间", "仓库编码", "仓库名称", "物料编码", "物料名称", "类别", "批号",
                        "业务类型", "变动数量", "单位", "关联单号", "操作人"),
                rows);
    }

    private ReportTable stockSummaryReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusMonths(1) : from;
        LocalDateTime start = f.atStartOfDay();
        LocalDateTime end = t.plusDays(1).atStartOfDay();

        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();

        // 现存结存（按仓库 + 物料）
        record Key(Long whId, Long itemId) {}
        Map<Key, BigDecimal> onHand = new LinkedHashMap<>();
        for (Stock s : stocks.findByQtyGreaterThan(BigDecimal.ZERO)) {
            Item item = im.get(s.getItemId());
            Warehouse wh = wm.get(s.getWarehouseId());
            if (item == null || wh == null || FormulaAccess.hidesStock(wh.getKind(), item.getItemType())) continue;
            onHand.merge(new Key(s.getWarehouseId(), s.getItemId()), s.getQty(), BigDecimal::add);
        }

        // 区间内入库/出库汇总（销售/只读账号不可见生产发料/退料用量，防止反推配方）
        boolean hideFormula = FormulaAccess.hidden();
        List<StockTxn> periodTxns = txns.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByIdDesc(start, end);
        Map<Long, Batch> bm = batches.findAllById(periodTxns.stream().map(StockTxn::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Key, BigDecimal> inMap = new LinkedHashMap<>();
        Map<Key, BigDecimal> outMap = new LinkedHashMap<>();
        for (StockTxn tx : periodTxns) {
            if (hideFormula && (tx.getTxnType() == TxnType.ISSUE || tx.getTxnType() == TxnType.ISSUE_BACK)) {
                continue;
            }
            Batch b = bm.get(tx.getBatchId());
            if (b == null) continue;
            Item item = im.get(b.getItemId());
            Warehouse wh = wm.get(tx.getWarehouseId());
            if (item == null || wh == null || FormulaAccess.hidesStock(wh.getKind(), item.getItemType())) continue;
            Key k = new Key(tx.getWarehouseId(), b.getItemId());
            onHand.putIfAbsent(k, BigDecimal.ZERO);
            if (tx.getQtyDelta().signum() > 0) {
                inMap.merge(k, tx.getQtyDelta(), BigDecimal::add);
            } else {
                outMap.merge(k, tx.getQtyDelta().abs(), BigDecimal::add);
            }
        }

        List<Key> keys = onHand.keySet().stream()
                .sorted(Comparator.comparing((Key k) -> wm.get(k.whId()).getCode())
                        .thenComparing(k -> im.get(k.itemId()).getItemType().ordinal())
                        .thenComparing(k -> im.get(k.itemId()).getCode()))
                .toList();

        List<List<Object>> rows = new ArrayList<>();
        for (Key k : keys) {
            Warehouse wh = wm.get(k.whId());
            Item item = im.get(k.itemId());
            BigDecimal inQty = inMap.getOrDefault(k, BigDecimal.ZERO);
            BigDecimal outQty = outMap.getOrDefault(k, BigDecimal.ZERO);
            BigDecimal endQty = onHand.getOrDefault(k, BigDecimal.ZERO);
            rows.add(row(wh.getCode(), wh.getName(), item.getCode(), item.getName(), item.getItemType().getLabel(),
                    item.getUnit(), inQty, outQty, endQty));
        }
        return new ReportTable("仓库收发存汇总（" + f + " 至 " + t + "）",
                List.of("仓库编码", "仓库名称", "物料编码", "物料名称", "类别", "单位",
                        "期间入库", "期间出库", "当前结存"),
                rows);
    }
}
