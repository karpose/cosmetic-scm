package com.cosmetic.scm.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.InvDocStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Warehouse;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 仓储待办：已过期未冻结库存、待复核盘点单、退货隔离区超期滞留库存。 */
@Component
@Order(95)
@RequiredArgsConstructor
public class InventoryTodoProvider implements TodoProvider {

    private static final int RETURN_OVERDUE_DAYS = 7;

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "EXPIRED_UNFROZEN_STOCK", Set.of(Role.QA, Role.QSO, Role.WAREHOUSE),
            "INV_ADJUST_PENDING", Set.of(Role.WAREHOUSE, Role.QA, Role.QSO, Role.ADMIN),
            "RETURN_ZONE_OVERDUE", Set.of(Role.QA, Role.WAREHOUSE));

    private final StockRepository stocks;
    private final BatchRepository batches;
    private final InvDocRepository docs;
    private final StockTxnRepository txns;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        LocalDate today = time.today();
        List<Stock> positive = stocks.findByQtyGreaterThan(BigDecimal.ZERO);

        if (!positive.isEmpty()) {
            Map<Long, Batch> bm = batches.findAllById(positive.stream().map(Stock::getBatchId).distinct().toList())
                    .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
            Map<Long, Warehouse> wm = lookup.warehouseMap();

            // 1. 已过期但仍处于“已放行”状态的库存批次
            Set<Long> expiredBatchIds = new java.util.LinkedHashSet<>();
            for (Stock s : positive) {
                Batch b = bm.get(s.getBatchId());
                if (b != null && b.getStatus() == BatchStatus.RELEASED && ShelfLife.isExpired(b.getExpDate(), today)) {
                    expiredBatchIds.add(b.getId());
                }
            }
            for (Long bid : expiredBatchIds) {
                Batch b = bm.get(bid);
                todos.add(new Todo("EXPIRED_UNFROZEN_STOCK", "已过期批次未冻结", "bad",
                        b.getBatchNo(), "到期 " + b.getExpDate(),
                        "该批次已过有效期但状态仍为“已放行”且有在库库存，请立即冻结并评估报废", "/quality"));
            }

            // 2. 退货隔离区滞留超过 7 天的库存
            List<Long> returnWhIds = wm.values().stream()
                    .filter(w -> w.getKind() == WarehouseKind.RETURN)
                    .map(Warehouse::getId).toList();
            if (!returnWhIds.isEmpty()) {
                List<Stock> retStocks = positive.stream()
                        .filter(s -> returnWhIds.contains(s.getWarehouseId())).toList();
                if (!retStocks.isEmpty()) {
                    List<Long> retBatchIds = retStocks.stream().map(Stock::getBatchId).distinct().toList();
                    Map<String, LocalDateTime> firstInMap = txns.firstIn(returnWhIds, retBatchIds).stream()
                            .collect(Collectors.toMap(
                                    f -> f.getWarehouseId() + ":" + f.getBatchId(),
                                    StockTxnRepository.FirstTxn::getFirstAt,
                                    (a, b) -> a.isBefore(b) ? a : b));
                    for (Stock s : retStocks) {
                        LocalDateTime first = firstInMap.get(s.getWarehouseId() + ":" + s.getBatchId());
                        if (first != null) {
                            long days = ChronoUnit.DAYS.between(first.toLocalDate(), today);
                            if (days > RETURN_OVERDUE_DAYS) {
                                Batch b = bm.get(s.getBatchId());
                                Warehouse w = wm.get(s.getWarehouseId());
                                todos.add(new Todo("RETURN_ZONE_OVERDUE", "退货隔离区超期未处置", "warn",
                                        b == null ? "#" + s.getBatchId() : b.getBatchNo(), w.getName(),
                                        "已在退货隔离区滞留 " + days + " 天（数量 " + s.getQty().stripTrailingZeros().toPlainString() + "），请尽快完成质量处置",
                                        "/returns"));
                            }
                        }
                    }
                }
            }
        }

        // 3. 待复核的盘点调整单
        List<InvDoc> pendingDocs = docs.findByStatusOrderByIdDesc(InvDocStatus.PENDING_APPROVAL);
        for (InvDoc d : pendingDocs) {
            Warehouse wh = lookup.warehouse(d.getFromWhId());
            todos.add(new Todo("INV_ADJUST_PENDING", "盘点调整待复核", "warn",
                    d.getDocNo(), wh.getName(),
                    "由 " + d.getCreatedBy() + " 提交，需由其他人员复核确认后方可入账", "/inventory-ops"));
        }

        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
