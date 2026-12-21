package com.cosmetic.scm.oemsupply;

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

/** 总览待办：品牌供料的验收标准（检查要点第 12 项）。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(70)
@RequiredArgsConstructor
public class OemSupplyTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("OEM_SPEC_ACK", Set.of(Role.QA, Role.QSO)));

    private final OemSupplyService oemSupply;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 品牌供料的验收标准（检查要点第 12 项）：有现行标准、受托厂还没确认这一版的
        for (com.cosmetic.scm.oemsupply.OemSupplyService.Row r : oemSupply.awaitingAck()) {
            todos.add(new Todo("OEM_SPEC_ACK", "受托厂没确认物料验收标准", "warn", r.itemName(), r.specNo(),
                    "受托厂 " + r.factoryName() + "，现行第 " + r.specVersion() + " 版" + (r.state() == com.cosmetic.scm.domain.rules.SupplySpecRule.State.OUTDATED
                            ? "，确认的还是第 " + r.lastAck().specVersion() + " 版" : "") + "，委托单 " + String.join("、", r.moNos()), "/specs?tab=oem"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
