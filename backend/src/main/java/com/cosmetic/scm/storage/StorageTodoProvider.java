package com.cosmetic.scm.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(100)
@RequiredArgsConstructor
public class StorageTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "STORAGE_EXCURSION", Set.of(Role.WAREHOUSE, Role.QA, Role.QSO),
            "STORAGE_RECORD_MISSING", Set.of(Role.WAREHOUSE, Role.QA),
            "STOCK_CHECK_DUE", Set.of(Role.WAREHOUSE, Role.QA),
            "STOCK_CHECK_ABNORMAL", Set.of(Role.QA, Role.QSO));

    private final StorageMonitorService storageMonitor;
    private final StockCheckFacts stockChecks;
    private final com.cosmetic.scm.common.TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 贮存区域温湿度（检查要点第 16、20 项）：仍超限的、昨天漏记的
        for (StorageMonitorService.TodoRow r : storageMonitor.todos()) {
            boolean out = "OUT".equals(r.kind());
            todos.add(new Todo(out ? "STORAGE_EXCURSION" : "STORAGE_RECORD_MISSING", out ? "贮存区域温湿度超限" : "温湿度漏记", out ? "bad" : "warn",
                    r.areaName(), r.areaCode(), r.detail(), out ? "/storage-env?tab=excursions" : "/storage-env"));
        }
        // 在库成品定期检查（第 20 项第 3 点）：到期没检查的仓库；查出异常但还能出库的批次
        for (StockCheckFacts.WarehouseState s : stockChecks.states(time.today())) {
            if (s.due()) {
                todos.add(new Todo("STOCK_CHECK_DUE", "在库成品要检查", "warn", s.warehouseName(), s.batchCount() + " 批",
                        "应在 " + s.nextDue() + " 前检查，" + (s.lastChecked() == null ? "还没有检查记录" : "上次检查 " + s.lastChecked()), "/storage-env?tab=stockChecks"));
            }
        }
        for (com.cosmetic.scm.inventory.Batch b : stockChecks.abnormalStillReleased()) {
            todos.add(new Todo("STOCK_CHECK_ABNORMAL", "在库检查异常的批次还能出库", "bad", b.getBatchNo(), b.getBatchNo(),
                    "偏差还没关闭，批次仍是已放行，请评估是否冻结、报废或召回", "/quality"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
