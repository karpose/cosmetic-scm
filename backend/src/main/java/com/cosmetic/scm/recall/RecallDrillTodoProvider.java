package com.cosmetic.scm.recall;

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

/** 总览待办：召回演练（检查要点第 24 项）。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(500)
@RequiredArgsConstructor
public class RecallDrillTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("RECALL_DRILL_REVIEW", Set.of(Role.QSO)),
            Map.entry("RECALL_DRILL_DUE", Set.of(Role.QA, Role.QSO)));

    private final RecallDrillService recallDrills;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 召回演练（检查要点第 24 项）：待审核的、超过周期没有审核过的演练
        for (com.cosmetic.scm.recall.RecallDrillService.DrillView d : recallDrills.pendingReview()) {
            todos.add(new Todo("RECALL_DRILL_REVIEW", "召回演练待审核", "warn", d.itemName(), d.drillNo(),
                    "批号 " + d.batchNo() + "，" + (d.met() ? "达标" : "没达标") + "，用时 " + d.elapsedHours() + " 小时，" + d.submittedBy() + " 提交",
                    "/quality-events?tab=drills"));
        }
        recallDrills.due().ifPresent(d -> todos.add(new Todo("RECALL_DRILL_DUE", "召回演练到期", "warn", "召回演练", d.ref(),
                d.detail() + "，请选一个已发货的成品批次做一次模拟召回", "/quality-events?tab=drills")));
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
