package com.cosmetic.scm.qms;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.QsoReportRule;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：质量安全负责人授权快到期、角色没有任职或授权、授权没有登记法定代表人书面同意、体系运行报告到期和待签收。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(40)
@RequiredArgsConstructor
public class QsoTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("QSO_DELEGATION_EXPIRING", Set.of(Role.QSO)),
            Map.entry("QSO_UNAUTHORIZED", Set.of(Role.ADMIN, Role.QSO)),
            Map.entry("QSO_DELEGATION_CONSENT", Set.of(Role.QSO)),
            Map.entry("QSO_REPORT_DUE", Set.of(Role.QSO)),
            Map.entry("QSO_REPORT_RECEIPT", Set.of(Role.ADMIN, Role.QSO)));

    private final QsoService qso;
    private final QsoReportService reports;
    private final TimeProvider time;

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
        QsoReportService.Check check = reports.check(time.today());
        if (check.due() != null && check.state() != QsoReportRule.State.OK) {
            boolean late = check.state() == QsoReportRule.State.OVERDUE;
            todos.add(new Todo("QSO_REPORT_DUE", late ? "向法定代表人的书面报告已逾期" : "该向法定代表人书面报告了", late ? "bad" : "warn", "质量管理体系运行报告",
                    check.last() == null ? "还没有报告" : check.last().reportNo(), "截止 " + check.due() + (check.last() == null ? "" : "，上次 " + check.last().reportOn()),
                    "/qso?tab=reports"));
        }
        for (QsoReportService.ReportView r : check.unreceived()) {
            todos.add(new Todo("QSO_REPORT_RECEIPT", "体系运行报告待法定代表人签收", "warn", r.qsoName(), r.reportNo(),
                    "报告期 " + r.periodFrom() + " 至 " + r.periodTo() + "，" + r.reportOn() + " 报告", "/qso?tab=reports"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
