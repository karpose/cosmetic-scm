package com.cosmetic.scm.batchfix;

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

/** 总览待办：批次信息更正待审批。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(300)
@RequiredArgsConstructor
public class BatchCorrectionTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("BATCH_CORRECTION", Set.of(Role.QSO)));

    private final BatchCorrectionRepository batchCorrections;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (var row : batchCorrections.byStatus(com.cosmetic.scm.batchfix.BatchCorrection.Status.PENDING)) {
            var c = row.getCorrection();
            todos.add(new Todo("BATCH_CORRECTION", "批次更正待审批", "warn", row.getBatchNo(), c.getCorrectionNo(),
                    "申请人 " + c.getRequestedBy(), "/quality?tab=corrections"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
