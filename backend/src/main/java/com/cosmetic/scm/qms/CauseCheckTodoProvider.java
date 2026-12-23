package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.CauseCheckStatus;
import com.cosmetic.scm.domain.Role;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：有因启动自查待批准、自查报告快到报送期限或逾期、还没走完的自查。 */
@Component
@Order(560)
@RequiredArgsConstructor
public class CauseCheckTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "CAUSE_CHECK_APPROVE", Set.of(Role.QSO),
            "CAUSE_CHECK_REPORT", Set.of(Role.QA, Role.QSO),
            "CAUSE_CHECK_OPEN", Set.of(Role.QA, Role.QSO));

    private final CauseCheckService checks;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        LocalDate today = time.today();
        List<Todo> todos = new ArrayList<>();
        for (CauseCheckService.CheckView k : checks.running()) {
            String link = "/quality-events?tab=causeChecks&check=" + k.id();
            String subject = k.itemName() == null ? k.causeLabel() : k.itemName();
            if (k.authorityDue() != null && k.authorityOn() == null) {
                boolean late = k.authorityDue().isBefore(today);
                todos.add(new Todo("CAUSE_CHECK_REPORT", late ? "自查报告报送已逾期" : "自查报告待报送", late ? "bad" : "warn", subject, k.checkNo(),
                        (late ? "应于 " : "须于 ") + k.authorityDue() + " 前报送监测机构和药监部门，现在" + k.statusLabel(), link));
            }
            if (k.status() == CauseCheckStatus.SUBMITTED) {
                todos.add(new Todo("CAUSE_CHECK_APPROVE", "有因启动自查报告待批准", "warn", subject, k.checkNo(), k.submittedBy() + " 提交", link));
            } else {
                todos.add(new Todo("CAUSE_CHECK_OPEN", "有因启动自查还没走完", "warn", subject, k.checkNo(), k.status() == CauseCheckStatus.OPEN ? "自查中，待提交报告"
                        : k.repReportedOn() == null ? "已批准，待报告法定代表人和反馈部门" : "整改完成后评估风险、解除控制", link));
            }
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
