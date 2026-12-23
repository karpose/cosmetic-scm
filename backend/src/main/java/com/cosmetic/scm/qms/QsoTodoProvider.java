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
import com.cosmetic.scm.domain.rules.QsoTrainingRule;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：质量安全负责人授权快到期、角色没有任职或授权、授权没有登记法定代表人书面同意、体系运行报告到期和待签收、考核评估和年度学时。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(40)
@RequiredArgsConstructor
public class QsoTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("QSO_DELEGATION_EXPIRING", Set.of(Role.QSO)),
            Map.entry("QSO_UNAUTHORIZED", Set.of(Role.ADMIN, Role.QSO)),
            Map.entry("QSO_DELEGATION_CONSENT", Set.of(Role.QSO)),
            Map.entry("QSO_EVALUATION", Set.of(Role.ADMIN)),
            Map.entry("QSO_TRAINING_HOURS", Set.of(Role.ADMIN, Role.QSO)),
            Map.entry("QSO_REPORT_DUE", Set.of(Role.QSO)),
            Map.entry("DEPT_ASSESSMENT_DUE", Set.of(Role.QSO)),
            Map.entry("DEPT_ASSESSMENT_RECEIPT", Set.of(Role.ADMIN, Role.QSO)),
            Map.entry("QSO_REPORT_RECEIPT", Set.of(Role.ADMIN, Role.QSO)));

    private final QsoService qso;
    private final QsoReportService reports;
    private final QsoEvaluationService evaluations;
    private final DeptAssessmentService deptAssessments;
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
        DeptAssessmentService.Check dept = deptAssessments.check(time.today());
        if (dept.due() != null && dept.state() != QsoReportRule.State.OK) {
            boolean late = dept.state() == QsoReportRule.State.OVERDUE;
            todos.add(new Todo("DEPT_ASSESSMENT_DUE", late ? "部门责任制评估已逾期" : "该评估各部门落实责任制的情况了", late ? "bad" : "warn", "部门责任制评估", "—",
                    "截止 " + dept.due() + (dept.lastOn() == null ? "" : "，上次 " + dept.lastOn()), "/qso?tab=deptAssessments"));
        }
        for (DeptAssessmentService.Pending p : dept.unreceived()) {
            todos.add(new Todo("DEPT_ASSESSMENT_RECEIPT", "部门责任制评估待法定代表人签收", "warn", "部门责任制评估", p.assessNo(), p.assessedOn() + " 评估", "/qso?tab=deptAssessments"));
        }
        QsoEvaluationService.Check e = evaluations.check(time.today());
        if (e.state() != null && (e.state() != QsoReportRule.State.OK || e.unqualified())) {
            boolean bad = e.unqualified() || e.state() == QsoReportRule.State.OVERDUE;
            // 总览所有内部岗位都能看，不写考核结论
            todos.add(new Todo("QSO_EVALUATION", "质量安全负责人考核评估要处理", bad ? "bad" : "warn", "质量安全负责人", "—",
                    e.unqualified() ? "上次考核评估有后续措施，落实后请重新考核评估" : "截止 " + e.due(), "/qso?tab=evaluation"));
        }
        if (e.state() != null && QsoTrainingRule.remind(e.hours(), time.today())) {
            todos.add(new Todo("QSO_TRAINING_HOURS", "质量安全负责人今年培训不足 40 学时", "warn", "质量安全负责人", String.valueOf(time.today().getYear()),
                    "已登记 " + e.hours().stripTrailingZeros().toPlainString() + " 学时，还差 " + QsoTrainingRule.shortage(e.hours()).stripTrailingZeros().toPlainString() + " 学时", "/qso?tab=evaluation"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
