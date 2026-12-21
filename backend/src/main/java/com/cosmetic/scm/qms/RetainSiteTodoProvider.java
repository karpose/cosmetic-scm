package com.cosmetic.scm.qms;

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

/** 总览待办：留样地点（检查要点第 15 项）。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(400)
@RequiredArgsConstructor
public class RetainSiteTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("RETAIN_SITE_UNASSIGNED", Set.of(Role.QA)),
            Map.entry("RETAIN_SITE_REPORT", Set.of(Role.QA, Role.QSO)));

    private final RetainSiteService retainSites;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 留样地点（检查要点第 15 项）：其他经营场所首次留样后 20 个工作日内要报告；在库留样没有指定地点
        for (com.cosmetic.scm.qms.RetainSiteService.TodoRow r : retainSites.todos()) {
            boolean unassigned = "UNASSIGNED".equals(r.kind());
            todos.add(new Todo(unassigned ? "RETAIN_SITE_UNASSIGNED" : "RETAIN_SITE_REPORT", unassigned ? "留样未指定地点"
                    : "NOT_ALLOWED".equals(r.kind()) ? "留样地点不符合要求" : r.bad() ? "留样地点逾期未报告" : "留样地点待报告",
                    r.bad() ? "bad" : "warn", r.title(), r.ref(), r.detail(), unassigned ? "/qms?tab=retains" : "/qms?tab=retainSites"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
