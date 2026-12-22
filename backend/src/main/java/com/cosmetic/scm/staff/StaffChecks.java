package com.cosmetic.scm.staff;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.domain.TrainingPlanStatus;
import com.cosmetic.scm.domain.rules.StaffHealthRule;

/**
 * 健康检查、上岗考核和培训计划的核对：页面、总览待办、GMP 自查第 11 项共用。静态方法，只依赖仓库接口，不注入服务。
 * 健康信息敏感：给总览和自查用的文字只有人数，不带姓名和结论。
 */
public final class StaffChecks {

    /** last：最近一次有效的健康检查；firstChecked：最早一次；postPassedOn：现岗位最早一次考核合格的日期，没有为空。 */
    public record Row(StaffMember staff, HealthCheck last, LocalDate firstChecked, StaffHealthRule.State health, LocalDate postPassedOn) {

        /** 上岗后才首次健康检查。 */
        boolean checkedLate() {
            return staff.isDirectProduction() && firstChecked != null && firstChecked.isAfter(staff.getPostSince());
        }

        /** 上岗后才考核合格。 */
        boolean passedLate() {
            return postPassedOn != null && postPassedOn.isAfter(staff.getPostSince());
        }
    }

    /** plan 为空表示那一年没有计划；overdue：过了计划日期、还没有培训记录的年度培训。 */
    public record PlanCheck(int year, TrainingPlan plan, List<TrainingPlanItem> overdue) {
        public boolean approved() {
            return plan != null && plan.getStatus() == TrainingPlanStatus.APPROVED;
        }
    }

    private StaffChecks() {
    }

    public static List<Row> rows(HealthCheckRepository checks, TrainingAttendeeRepository attendees, List<StaffMember> staff, LocalDate day) {
        if (staff.isEmpty()) {
            return List.of();
        }
        List<Long> ids = staff.stream().map(StaffMember::getId).toList();
        Map<Long, HealthCheck> last = new HashMap<>();
        Map<Long, LocalDate> first = new HashMap<>();
        // 按检查日期从早到晚，后面的覆盖前面的
        for (HealthCheck c : checks.findByStaffIdInAndVoidedAtIsNullAndCheckedOnLessThanEqualOrderByCheckedOnAscIdAsc(ids, day)) {
            last.put(c.getStaffId(), c);
            first.putIfAbsent(c.getStaffId(), c.getCheckedOn());
        }
        Map<String, LocalDate> passed = new HashMap<>();
        attendees.findPostPasses(ids, day).forEach(p -> passed.put(p.getStaffId() + "/" + p.getPostName(), p.getPassedOn()));
        return staff.stream().map(s -> {
            HealthCheck c = last.get(s.getId());
            return new Row(s, c, first.get(s.getId()),
                    StaffHealthRule.state(s.isDirectProduction(), c == null ? null : c.getValidUntil(), c == null ? null : c.isFit(), day),
                    passed.get(s.getId() + "/" + s.getPostName()));
        }).toList();
    }

    public static PlanCheck plan(TrainingPlanRepository plans, TrainingPlanItemRepository items, TrainingSessionRepository sessions, int year, LocalDate day) {
        TrainingPlan plan = plans.findByPlanYear(year).orElse(null);
        // 批准过、正在调整的计划，原来的各项仍要按期完成
        if (plan == null || plan.getApprovedAt() == null) {
            return new PlanCheck(year, plan, List.of());
        }
        List<TrainingPlanItem> due = items.findByPlanIdInOrderById(List.of(plan.getId())).stream()
                .filter(i -> i.getDueOn() != null && i.getDueOn().isBefore(day)).toList();
        if (due.isEmpty()) {
            return new PlanCheck(year, plan, due);
        }
        Set<Long> done = Set.copyOf(sessions.findDoneItemIds(due.stream().map(TrainingPlanItem::getId).toList(), day));
        return new PlanCheck(year, plan, due.stream().filter(i -> !done.contains(i.getId())).toList());
    }

    /** 自查第 11 项用：按期间结束日（最晚今天）在岗的人核对，返回要注意的地方，没有为空。 */
    public static List<String> problems(StaffMemberRepository staff, HealthCheckRepository checks, TrainingAttendeeRepository attendees,
                                        TrainingPlanRepository plans, TrainingPlanItemRepository items, TrainingSessionRepository sessions,
                                        LocalDate from, LocalDate day) {
        List<String> out = new ArrayList<>();
        List<StaffMember> onDuty = staff.findOnDuty(day);
        if (onDuty.isEmpty()) {
            out.add("还没有登记从业人员档案，健康检查和培训无法核对");
        }
        List<Row> rows = rows(checks, attendees, onDuty, day).stream().filter(r -> !r.staff().getPostSince().isAfter(day)).toList();
        count(out, rows.stream().filter(r -> r.health().problem()).count(), "直接从事化妆品生产活动的人员里，%d 人没有有效的健康检查（没有记录、过期或结论不宜）");
        count(out, rows.stream().filter(r -> !r.staff().getPostSince().isBefore(from) && r.checkedLate()).count(), "期间内 %d 人上岗后才首次健康检查");
        count(out, rows.stream().filter(r -> r.postPassedOn() == null).count(), "%d 人没有现岗位的入职或调岗培训考核合格记录");
        count(out, rows.stream().filter(r -> !r.staff().getPostSince().isBefore(from) && r.passedLate()).count(), "期间内 %d 人上岗后才考核合格");
        for (int year = from.getYear(); year <= day.getYear(); year++) {
            PlanCheck p = plan(plans, items, sessions, year, day);
            if (!p.approved()) {
                out.add(year + " 年的培训计划" + (p.plan() == null ? "还没有编制" : "还没有批准"));
            }
            count(out, p.overdue().size(), year + " 年培训计划有 %d 项过了计划日期还没有培训记录");
        }
        return out;
    }

    private static void count(List<String> out, long n, String text) {
        if (n > 0) {
            out.add(text.formatted(n));
        }
    }
}
