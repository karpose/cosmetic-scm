package com.cosmetic.scm.oemsupervision;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：受托生产监督（检查要点第 9、18 项）。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(60)
@RequiredArgsConstructor
public class OemSupervisionTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("OEM_SUPERVISION_REVIEW", Set.of(Role.QSO)),
            Map.entry("OEM_SUPERVISION_DUE", Set.of(Role.QA, Role.QSO, Role.PRODUCTION)));

    private final OemSupervisionService oemSupervision;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 受托生产监督（检查要点第 9、18 项）
        for (com.cosmetic.scm.oemsupervision.OemSupervisionService.RecordView r : oemSupervision.pendingReview()) {
            todos.add(new Todo("OEM_SUPERVISION_REVIEW", "受托生产监督待审核", "warn", r.factoryName(), r.supervisionNo(),
                    r.supervisedOn() + " " + r.methodLabel() + "，" + r.conclusionLabel() + "，" + r.submittedBy() + " 提交", "/oem-supervision"));
        }
        for (com.cosmetic.scm.oemsupervision.OemSupervisionService.FactoryRow f : oemSupervision.dueFactories()) {
            todos.add(new Todo("OEM_SUPERVISION_DUE", "受托厂监督到期", "warn", f.factoryName(), f.factoryCode(),
                    f.openOrders() + " 张委托单在做，" + (f.lastSupervised() == null ? "还没有监督记录" : "最近一次监督 " + f.lastSupervised() + "，超过 "
                            + oemSupervision.intervalDays() + " 天"), "/oem-supervision?tab=factories"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
