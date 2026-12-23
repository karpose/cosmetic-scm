package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.ConsistencyRule.State;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：生产一致性审核待审核；有没完工的生产单，却没有有效审核或到期要回顾的。 */
@Component
@Order(27)
@RequiredArgsConstructor
public class ConsistencyTodoProvider implements TodoProvider {

    private static final String LINK = "/formulas?tab=consistency";

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "CONSISTENCY_REVIEW", Set.of(Role.QSO),
            "CONSISTENCY_DUE", Set.of(Role.MASTER_DATA, Role.QA, Role.QSO));

    private final ConsistencyReviewService service;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (ConsistencyReviewService.ReviewView r : service.pending()) {
            todos.add(new Todo("CONSISTENCY_REVIEW", "生产一致性待审核", "warn", r.fgName(), r.reviewNo(), r.factoryName() + "，" + r.kindLabel() + "，" + r.createdBy() + " 送审", LINK));
        }
        for (ConsistencyReviewService.PairView p : service.pairs()) {
            if (p.openOrders() > 0 && p.pendingNo() == null && p.state() != State.OK) {
                todos.add(new Todo("CONSISTENCY_DUE", p.state() == State.FAILED ? "生产与备案资料不一致" : "生产一致性要审核", p.state() == State.FAILED ? "bad" : "warn",
                        p.fgName(), p.fgCode(), p.factoryName() + "：" + p.stateLabel() + "，" + p.detail() + "（" + p.openOrders() + " 张生产单没完工）", LINK));
            }
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
