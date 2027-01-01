package com.cosmetic.scm.planning;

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

/** 计划与排程待办：成品低于再订货点、待发料工单缺料、在途采购交期晚于工单最晚齐料日。 */
@Component
@Order(88)
@RequiredArgsConstructor
public class PlanningTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "PLANNING_ROP_SHORTAGE", Set.of(Role.PRODUCTION, Role.PURCHASE, Role.ADMIN),
            "PLANNING_KITTING_SHORTAGE", Set.of(Role.PRODUCTION, Role.PURCHASE, Role.WAREHOUSE, Role.ADMIN),
            "PLANNING_PO_LATE_FOR_MO", Set.of(Role.PURCHASE, Role.PRODUCTION, Role.ADMIN));

    private final PlanningService planning;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();

        // 1. 低于再订货点的在售成品（不含金额）
        for (PlanningService.FgRow r : planning.finishedGoods(new PlanningService.PlanParams(90, 30, 15, 60))) {
            if (r.belowReorderPoint()) {
                out.add(new Todo("PLANNING_ROP_SHORTAGE", "成品低于再订货点", "warn",
                        r.code(), r.name(),
                        "预计可用 " + r.projected().stripTrailingZeros().toPlainString()
                                + " 低于再订货点 " + r.reorderPoint().stripTrailingZeros().toPlainString()
                                + "，建议补产 " + r.suggested().stripTrailingZeros().toPlainString() + " " + r.unit(),
                        "/planning"));
            }
        }

        // 2. 待发料工单缺料 / 在途采购交期冲突（不暴露具体配方用量，只提示缺料项数）
        for (PlanningService.KittingOrderRow k : planning.kittingCheck()) {
            if ("SHORTAGE".equals(k.status())) {
                out.add(new Todo("PLANNING_KITTING_SHORTAGE", "工单缺料待补采", "bad",
                        k.moNo(), k.fgName(),
                        "齐套率 " + k.kittingPct() + "%（" + k.readyItems() + "/" + k.totalBrandItems()
                                + " 项就绪），计划日期 " + k.plannedDate() + "，请尽快处理补采或调整排程",
                        "/planning"));
            } else {
                long lateCount = k.shortages().stream().filter(PlanningService.KittingShortage::poLate).count();
                if (lateCount > 0) {
                    out.add(new Todo("PLANNING_PO_LATE_FOR_MO", "在途采购交期晚于齐料日", "warn",
                            k.moNo(), k.fgName(),
                            "有 " + lateCount + " 种在途物料预计到货日晚于最晚齐料日 " + k.needBy() + "，请催货或调整工单排程",
                            "/planning"));
                }
            }
        }
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
