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

/** 总览待办：质量安全负责人授权快到期、角色没有任职或授权、授权没有登记法定代表人书面同意。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(40)
@RequiredArgsConstructor
public class QsoTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("QSO_DELEGATION_EXPIRING", Set.of(Role.QSO)),
            Map.entry("QSO_UNAUTHORIZED", Set.of(Role.ADMIN, Role.QSO)),
            Map.entry("QSO_DELEGATION_CONSENT", Set.of(Role.QSO)));

    private final QsoService qso;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (com.cosmetic.scm.qms.QsoService.DelegationView d : qso.expiringSoon()) {
            todos.add(new Todo("QSO_DELEGATION_EXPIRING", "协助履职授权快到期", "warn", d.delegateName(), d.delegationNo(), d.dutyLabels() + "，" + d.validTo() + " 到期", "/qso"));
        }
        for (com.cosmetic.scm.qms.QsoService.UserCheck u : qso.unauthorized()) {
            todos.add(new Todo("QSO_UNAUTHORIZED", "质量安全负责人角色没有任职或授权", "bad", u.displayName() == null ? u.username() : u.displayName(), u.username(),
                    "不是现任，也没有生效的协助履职授权，却能签批放行", "/qso"));
        }
        for (com.cosmetic.scm.qms.QsoService.DelegationView d : qso.consentMissing()) {
            todos.add(new Todo("QSO_DELEGATION_CONSENT", "协助履职授权没有登记法定代表人书面同意", "warn", d.delegateName(), d.delegationNo(),
                    d.dutyLabels() + "，请补登法定代表人书面同意的日期和被授权人的资质", "/qso"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
