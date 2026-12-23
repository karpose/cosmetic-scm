package com.cosmetic.scm.master;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.security.FormulaAccess;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：法规目录变了以后不符合的生效配方。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(10)
@RequiredArgsConstructor
public class RegulatoryTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("REG_VIOLATION", Set.of(Role.QA, Role.QSO)));

    private final RegulatoryService regulatory;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 法规目录变了，生效配方可能已经不合规
        for (com.cosmetic.scm.master.RegulatoryService.Violation v : regulatory.violations()) {
            todos.add(new Todo("REG_VIOLATION", "配方不符合法规目录", "bad", v.fgName(), v.fgCode(), (FormulaAccess.hidden() ? v.withoutFormula() : v).message(), "/compliance?tab=regulatory"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
