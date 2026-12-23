package com.cosmetic.scm.complaint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.CauseCheckStatus;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.VigilanceDuty;
import com.cosmetic.scm.qms.CauseCheckRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：没有投诉处理人或监测人员，严重不良反应还没启动自查。投诉本身和上报期限的待办在 DashboardService。 */
@Component
@Order(550)
@RequiredArgsConstructor
public class ComplaintTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "VIGILANCE_STAFF", Set.of(Role.ADMIN, Role.QA, Role.QSO),
            "CAUSE_CHECK_MISSING", Set.of(Role.QA, Role.QSO));

    private final VigilanceStaffRepository staff;
    private final ComplaintRepository complaints;
    private final CauseCheckRepository causeChecks;
    private final UserRepository users;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        Set<String> usable = users.enabledInternalCandidates().stream().filter(u -> !u.isPortal()).map(AppUser::getUsername).collect(Collectors.toSet());
        List<VigilanceStaff> onDuty = staff.findByEndedOnIsNullOrderById().stream().filter(s -> usable.contains(s.getUsername())).toList();
        for (VigilanceDuty d : VigilanceDuty.values()) {
            if (ComplaintChecks.onDuty(onDuty, d, time.today()).isEmpty()) {
                todos.add(new Todo("VIGILANCE_STAFF", "还没有指定" + d.getLabel() + "人员", "warn", d.getLabel(), "—", "指定后才能分派和调查投诉", "/quality-events?tab=staff"));
            }
        }
        List<Complaint> grave = complaints.findByStatusAndCategoryAndSeverityIn(CaseStatus.OPEN, ComplaintCategory.ADVERSE, ComplaintChecks.GRAVE);
        Set<Long> valid = causeChecks.findAllById(grave.stream().map(Complaint::getCauseCheckId).filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .filter(k -> k.getStatus() != CauseCheckStatus.CANCELLED).map(com.cosmetic.scm.qms.CauseCheck::getId).collect(Collectors.toSet());
        for (Complaint c : grave) {
            if (c.getCauseCheckId() == null || !valid.contains(c.getCauseCheckId())) {
                todos.add(new Todo("CAUSE_CHECK_MISSING", "不良反应还没有启动自查", "bad", c.getSeverity().getLabel() + "不良反应", c.getComplaintNo(),
                        "自查报告须于 " + ComplaintChecks.analysisDeadline(c) + " 前报送监测机构和药监部门", "/quality-events?tab=complaints"));
            }
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
