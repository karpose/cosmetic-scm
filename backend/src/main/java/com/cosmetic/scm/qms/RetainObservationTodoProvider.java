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

/** 总览待办：留样到期或逾期没有观察（检查要点第 16 项）。@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(450)
@RequiredArgsConstructor
public class RetainObservationTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of("RETAIN_OBSERVE", Set.of(Role.QA, Role.QSO));

    private final RetainObservationService observations;

    @Override
    public List<Todo> todos() {
        return observations.due().stream().map(r -> new Todo("RETAIN_OBSERVE", r.overdue() ? "留样观察逾期" : "留样今天要观察", r.overdue() ? "bad" : "warn",
                r.batchNo() + " " + r.itemName(), r.batchNo(),
                (r.siteName() == null ? "" : r.siteName() + " ") + r.location() + "，" + r.retainedOn() + " 留样，"
                        + (r.lastObservedOn() == null ? "还没有观察记录" : "最近一次观察 " + r.lastObservedOn()) + "，应在 " + r.nextDue() + " 前观察"
                        + (r.expDate() != null && r.nextDue().equals(r.expDate()) ? "（限期使用日期，使用期限内的最后一次）" : ""),
                "/qms?tab=retains&due=1")).toList();
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
