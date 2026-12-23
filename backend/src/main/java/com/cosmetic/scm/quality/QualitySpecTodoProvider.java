package com.cosmetic.scm.quality;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.FactoryTestRule;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：质量标准待签批、成品没有质量标准或没标出厂检验项目。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(800)
@RequiredArgsConstructor
public class QualitySpecTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("SPEC_REVIEW", Set.of(Role.QA, Role.QSO)),
            Map.entry("FG_FACTORY_TEST", Set.of(Role.MASTER_DATA, Role.QA, Role.QSO)));

    private final QualitySpecService qualitySpecs;
    private final FactoryTests factoryTests;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (com.cosmetic.scm.quality.QualitySpecService.SpecView s : qualitySpecs.waitingSignature()) {
            todos.add(new Todo("SPEC_REVIEW", "质量标准待签批", "warn", s.itemName(), s.specNo(), "V" + s.versionNo() + "：" + s.changeNote(), "/specs"));
        }
        // 正在生产或等放行的逐个提醒，其余的合成一条：上线初期成品多，逐个列会淹没别的待办
        List<FactoryTests.ProductRow> gaps = factoryTests.products().stream().filter(FactoryTests.ProductRow::todo).toList();
        for (FactoryTests.ProductRow p : gaps) {
            if (p.inUse()) {
                boolean noSpec = p.status() == FactoryTestRule.Status.NO_SPEC;
                todos.add(new Todo("FG_FACTORY_TEST", noSpec ? "成品没有质量标准" : "成品没标出厂检验项目", "warn", p.itemName(), p.itemCode(),
                        (p.batchNos().isEmpty() ? "" : "待放行 " + p.batchNos().size() + " 批") + (p.batchNos().isEmpty() || p.moNos().isEmpty() ? "" : "，")
                                + (p.moNos().isEmpty() ? "" : "没完工的生产单 " + p.moNos().size() + " 张") + "，" + (noSpec ? "请新建标准并标出出厂检验项目" : "请修订标准，标出出厂检验项目"),
                        "/specs?tab=factory"));
            }
        }
        long rest = gaps.stream().filter(p -> !p.inUse()).count();
        if (rest > 0) {
            todos.add(new Todo("FG_FACTORY_TEST", "成品出厂检验项目不全", "info", rest + " 个成品", "—", "没有生效的质量标准，或标准没有标出出厂检验项目", "/specs?tab=factory"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
