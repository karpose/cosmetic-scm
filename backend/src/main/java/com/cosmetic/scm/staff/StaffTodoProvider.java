package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.TrainingPlanStatus;
import com.cosmetic.scm.domain.rules.StaffHealthRule;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：健康检查、上岗考核、培训计划。总览所有内部岗位都能看，所以健康检查只写人数，不带姓名和结论。 */
@Component
@Order(38)
@RequiredArgsConstructor
public class StaffTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "STAFF_FILE", Set.of(Role.ADMIN, Role.QA),
            "STAFF_HEALTH", Set.of(Role.QA, Role.QSO),
            "STAFF_POST_TRAINING", Set.of(Role.QA, Role.QSO),
            "TRAINING_PLAN", Set.of(Role.QA, Role.QSO),
            "TRAINING_PLAN_APPROVE", Set.of(Role.QSO));

    private final StaffMemberRepository staff;
    private final HealthCheckRepository checks;
    private final TrainingAttendeeRepository attendees;
    private final TrainingPlanRepository plans;
    private final TrainingPlanItemRepository items;
    private final TrainingSessionRepository sessions;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        LocalDate today = time.today();
        List<Todo> todos = new ArrayList<>();
        List<StaffMember> active = staff.findByLeftOnIsNullOrderByStaffNoAsc();
        if (active.isEmpty()) {
            // 档案都没有时，其余几项没有核对的依据，只提醒这一条
            todos.add(new Todo("STAFF_FILE", "还没有登记从业人员档案", "warn", "从业人员", "—", "登记后才能核对健康检查和上岗培训", "/staff"));
            return todos;
        }
        List<StaffChecks.Row> rows = StaffChecks.rows(checks, attendees, active, today);
        long bad = rows.stream().filter(r -> r.health().problem()).count();
        long soon = rows.stream().filter(r -> r.health() == StaffHealthRule.State.DUE_SOON).count();
        if (bad + soon > 0) {
            todos.add(new Todo("STAFF_HEALTH", bad > 0 ? "从业人员健康检查要处理" : "从业人员健康检查快到期", bad > 0 ? "bad" : "warn", "从业人员", "—",
                    (bad > 0 ? bad + " 人没有有效的健康检查" : "") + (bad > 0 && soon > 0 ? "，" : "")
                            + (soon > 0 ? soon + " 人 " + StaffHealthRule.WARN_DAYS + " 天内到期" : ""), "/staff?due=health"));
        }
        long untrained = rows.stream().filter(r -> r.postPassedOn() == null).count();
        if (untrained > 0) {
            todos.add(new Todo("STAFF_POST_TRAINING", "没有上岗考核合格记录", "warn", "从业人员", "—", untrained + " 人没有现岗位的入职或调岗培训考核合格记录", "/staff?due=training"));
        }
        StaffChecks.PlanCheck plan = StaffChecks.plan(plans, items, sessions, today.getYear(), today);
        String name = today.getYear() + " 年培训计划";
        if (plan.plan() == null || plan.plan().getStatus() == TrainingPlanStatus.DRAFT) {
            todos.add(new Todo("TRAINING_PLAN", plan.plan() == null ? "今年还没有培训计划" : "培训计划还没有提交批准", "warn", name, "—",
                    "入职培训和年度培训计划要由质量安全负责人批准", "/staff?tab=plans"));
        }
        for (TrainingPlanItem i : plan.overdue()) {
            todos.add(new Todo("TRAINING_PLAN", "计划的培训过期没做", "warn", i.getTopic(), String.valueOf(today.getYear()), "计划 " + i.getDueOn() + " 前完成，对象 " + i.getAudience(),
                    "/staff?tab=plans"));
        }
        for (TrainingPlan p : plans.findByStatusOrderByPlanYear(TrainingPlanStatus.SUBMITTED)) {
            todos.add(new Todo("TRAINING_PLAN_APPROVE", "培训计划待批准", "warn", p.getPlanYear() + " 年培训计划", "第 " + p.getVersionNo() + " 版", p.getSubmittedBy() + " 提交",
                    "/staff?tab=plans"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
