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

/** 总览待办：法定代表人和授权委托书、关键环节没有负责部门（检查要点第 1、3 项）。@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(35)
@RequiredArgsConstructor
public class OrgTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("ORG_LEGAL_REP", Set.of(Role.ADMIN, Role.QSO)),
            Map.entry("ORG_DEPARTMENT", Set.of(Role.ADMIN, Role.QSO)));

    private final OrgService org;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (String p : org.repCheck().problems()) {
            todos.add(new Todo("ORG_LEGAL_REP", "法定代表人登记不全", "warn", "组织机构", "—", p, "/org"));
        }
        for (String p : org.deptCheck().problems()) {
            todos.add(new Todo("ORG_DEPARTMENT", "部门和职责不全", "warn", "组织机构", "—", p, "/org"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
