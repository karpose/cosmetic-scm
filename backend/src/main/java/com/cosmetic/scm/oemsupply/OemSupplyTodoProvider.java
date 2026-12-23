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
            Map.entry("OEM_SPEC_ACK", Set.of(Role.QA, Role.QSO)),
            Map.entry("OEM_RESULT_ACK", Set.of(Role.QA, Role.QSO)));

    private final OemSupplyService oemSupply;
    private final OemResultService oemResults;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 品牌供料的验收标准（检查要点第 12 项）：有现行标准、受托厂还没确认这一版的
        for (com.cosmetic.scm.oemsupply.OemSupplyService.Row r : oemSupply.awaitingAck()) {
            todos.add(new Todo("OEM_SPEC_ACK", "受托厂没确认物料验收标准", "warn", r.itemName(), r.specNo(),
                    "受托厂 " + r.factoryName() + "，现行第 " + r.specVersion() + " 版" + (r.state() == com.cosmetic.scm.domain.rules.SupplySpecRule.State.OUTDATED
                            ? "，确认的还是第 " + r.lastAck().specVersion() + " 版" : "") + "，委托单 " + String.join("、", r.moNos()), "/specs?tab=oem"));
        }
        // 验收结果：没完工的委托单里还没确认的批次，一家受托厂合成一条（一张单就有好几批）
        oemResults.awaitingAck().stream().collect(java.util.stream.Collectors.groupingBy(OemResultService.Row::factoryName, java.util.TreeMap::new,
                java.util.stream.Collectors.toList())).forEach((factory, list) -> todos.add(new Todo("OEM_RESULT_ACK", "受托厂没确认物料验收结果", "warn", factory,
                        list.get(0).batchNo() + (list.size() > 1 ? " 等 " + list.size() + " 批" : ""),
                        "品牌供料已发给受托厂，还没确认收到这些批次的验收结果", "/specs?tab=oemResults")));
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
