package com.cosmetic.scm.sales;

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

/** 总览待办：产品销售记录不全（检查要点第 19 项）。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(30)
@RequiredArgsConstructor
public class SalesRecordTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("SALES_RECORD_GAPS", Set.of(Role.SALES, Role.MASTER_DATA, Role.ADMIN)));

    private final SalesRecordService salesRecords;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 销售记录（检查要点第 19 项）：近 30 天出库里缺内容的行
        var sr = salesRecords.records(null, null);
        if (sr.incompleteRows() > 0) {
            todos.add(new Todo("SALES_RECORD_GAPS", "销售记录不全", "warn", "近 " + com.cosmetic.scm.sales.SalesRecordService.DEFAULT_DAYS + " 天 " + sr.incompleteRows() + " 行",
                    "—", String.join("，", sr.gapSummary()), "/sales?tab=records"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
