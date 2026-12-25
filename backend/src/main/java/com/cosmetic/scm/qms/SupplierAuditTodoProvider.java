package com.cosmetic.scm.qms;

import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：最近一次审核是“有条件合格”，还没有登记整改。审核到期的提醒在 DashboardService。 */
@Component
@Order(914)
@RequiredArgsConstructor
public class SupplierAuditTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of("SUPPLIER_RECTIFY", Set.of(Role.QA));

    private final SupplierAuditService audits;

    @Override
    public List<Todo> todos() {
        return audits.withoutRectification().stream().map(a -> new Todo("SUPPLIER_RECTIFY", "有条件合格还没登记整改", "warn", a.partnerName(), a.auditNo(),
                a.auditDate() + " 审核：" + a.findings(), "/qms?tab=audits")).toList();
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
