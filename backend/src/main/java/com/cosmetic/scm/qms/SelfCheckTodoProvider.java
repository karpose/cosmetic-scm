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

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：GMP 自查待签批、年度自查到期。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(600)
@RequiredArgsConstructor
public class SelfCheckTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("SELF_CHECK_APPROVE", Set.of(Role.QSO)),
            Map.entry("SELF_CHECK_REPORT", Set.of(Role.ADMIN, Role.QA, Role.QSO)),
            Map.entry("SELF_CHECK_DUE", Set.of(Role.QA, Role.QSO)));

    private final GmpSelfCheckService selfChecks;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        java.time.LocalDate today = time.today();
        List<Todo> todos = new ArrayList<>();
        for (com.cosmetic.scm.qms.GmpSelfCheckService.CheckRow r : selfChecks.waitingApproval()) {
            todos.add(new Todo("SELF_CHECK_APPROVE", "GMP 自查待签批", "warn", r.editionLabel(), r.checkNo(), "结论：" + r.conclusionLabel() + "，" + r.submittedBy() + " 提交", "/self-checks"));
        }
        // 签批后要报告法定代表人，并反馈质量安全相关部门（主体责任规定第二十条）
        for (GmpSelfCheckService.CheckRow r : selfChecks.waitingReport()) {
            todos.add(new Todo("SELF_CHECK_REPORT", "GMP 自查报告没走完", "warn", r.editionLabel(), r.checkNo(),
                    r.reportPending() && r.feedbackPending() ? "还没报告法定代表人，也没反馈相关部门" : r.reportPending() ? "还没报告法定代表人" : "还没反馈相关部门",
                    "/self-checks?check=" + r.id()));
        }
        // 年度自查：做过的才按 12 个月提醒（到期前 30 天开始）；从没做过的只在上线检查提示，不刷屏
        selfChecks.lastApproved().ifPresent(last -> {
            java.time.LocalDate due = last.getApprovedAt().toLocalDate().plusMonths(12);
            if (!selfChecks.anyOpen() && !due.minusDays(30).isAfter(today)) {
                boolean late = due.isBefore(today);
                todos.add(new Todo("SELF_CHECK_DUE", late ? "年度 GMP 自查已超期" : "年度 GMP 自查快到期", late ? "bad" : "warn", "上次 " + last.getCheckNo(),
                        last.getCheckNo(), "应在 " + due + " 前完成新一年的自查", "/self-checks"));
            }
        });
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
