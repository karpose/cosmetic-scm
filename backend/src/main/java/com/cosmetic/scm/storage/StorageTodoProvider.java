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
            "STORAGE_RECORD_MISSING", Set.of(Role.WAREHOUSE, Role.QA));

    private final StorageMonitorService storageMonitor;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 贮存区域温湿度（检查要点第 16、20 项）：仍超限的、昨天漏记的
        for (StorageMonitorService.TodoRow r : storageMonitor.todos()) {
            boolean out = "OUT".equals(r.kind());
            todos.add(new Todo(out ? "STORAGE_EXCURSION" : "STORAGE_RECORD_MISSING", out ? "贮存区域温湿度超限" : "温湿度漏记", out ? "bad" : "warn",
                    r.areaName(), r.areaCode(), r.detail(), out ? "/storage-env?tab=excursions" : "/storage-env"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
