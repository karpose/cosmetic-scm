package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：稳定性试验取样、结论、更正和保质期依据。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(1000)
@RequiredArgsConstructor
public class StabilityTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("STABILITY_DUE", Set.of(Role.QA, Role.QSO)),
            Map.entry("STABILITY_CONCLUDE", Set.of(Role.QA, Role.QSO)),
            Map.entry("STABILITY_CORRECTION", Set.of(Role.QSO)),
            Map.entry("STABILITY_REVIEW", Set.of(Role.QA, Role.QSO)),
            Map.entry("STABILITY_GAP", Set.of(Role.QA, Role.QSO)));

    private final StabilityService stability;
    private final StabilityChangeService stabilityChanges;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        java.time.LocalDate today = time.today();
        List<Todo> todos = new ArrayList<>();
        // 稳定性：错过取样时间这个点就补不回来了，提前 7 天提醒
        for (com.cosmetic.scm.plm.StabilityService.DuePull p : stability.due(today.plusDays(7))) {
            boolean late = p.dueDate().isBefore(today);
            todos.add(new Todo("STABILITY_DUE", late ? "稳定性取样已超期" : "稳定性取样快到期", late ? "bad" : "warn", p.fgName(), p.studyNo(), p.label() + "，计划 " + p.dueDate(), "/stability"));
        }
        for (com.cosmetic.scm.plm.StabilityService.StudyRow s : stability.waitingConclusion()) {
            todos.add(new Todo("STABILITY_CONCLUDE", "稳定性试验待写结论", "warn", s.fgName(), s.studyNo(), "时间点都完成了，请写结论", "/stability"));
        }
        for (com.cosmetic.scm.plm.StabilityChangeService.PendingCorrection c : stabilityChanges.pending()) {
            todos.add(new Todo("STABILITY_CORRECTION", "稳定性结果更正待审批", "warn", c.fgName(), c.studyNo(), c.pullLabel() + " " + c.testName() + "，" + c.requestedBy() + " 申请", "/stability"));
        }
        for (com.cosmetic.scm.plm.StabilityService.StudyRow s : stability.waitingSignature()) {
            todos.add(new Todo("STABILITY_REVIEW", "稳定性结论待签批", "warn", s.fgName(), s.studyNo(), "支持保质期 " + s.supportedMonths() + " 个月", "/stability"));
        }
        // 没做过的不进待办，上线初期不要刷屏，由上线检查提示
        for (com.cosmetic.scm.plm.StabilityService.ProductCoverage c : stability.coverage()) {
            if ("SHORT".equals(c.state())) {
                todos.add(new Todo("STABILITY_GAP", "保质期超过稳定性依据", "warn", c.fgName(), c.fgCode(), "标的 " + c.shelfMonths() + " 个月，依据只有 " + c.supportedMonths() + " 个月", "/stability?tab=products"));
            } else if ("STALE".equals(c.state())) {
                todos.add(new Todo("STABILITY_GAP", "稳定性依据要重新做", "warn", c.fgName(), c.fgCode(), "配方已变为 V" + c.versionNo() + "，已签批的结论是旧版本的", "/stability?tab=products"));
            }
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
