package com.cosmetic.scm.qms;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(475)
@RequiredArgsConstructor
public class RecordTodoProvider implements TodoProvider {
    private final RecordChecks checks;
    private final TimeProvider time;
    private static final Set<Role> ROLES = Set.of(Role.ADMIN, Role.QSO);

    @Override
    public List<Todo> todos() {
        var status = checks.asOf(time.today());
        List<Todo> out = new ArrayList<>();
        if (!status.review().ok()) out.add(new Todo("ACCESS_REVIEW", "账号权限待复核", "warn", "记录管理",
                "第 17 项", status.review().detail(), "/qms?tab=records"));
        if (!status.drill().ok()) out.add(new Todo("BACKUP_DRILL", "备份恢复待演练", "warn", "记录管理",
                "第 17 项", status.drill().detail(), "/qms?tab=records"));
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return Map.of("ACCESS_REVIEW", ROLES, "BACKUP_DRILL", ROLES);
    }
}
