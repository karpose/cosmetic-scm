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
            Map.entry("OEM_CHANGE_ASSESS", Set.of(Role.QSO)),
            Map.entry("OEM_STOPPED_ORDERS", Set.of(Role.QA, Role.QSO, Role.PRODUCTION)),
            Map.entry("OEM_SUPERVISION_DUE", Set.of(Role.QA, Role.QSO, Role.PRODUCTION)),
            Map.entry("OEM_SUPERVISION_PLAN_DUE", Set.of(Role.QA, Role.QSO, Role.PRODUCTION)),
            Map.entry("OEM_SUPERVISION_REPLIED", Set.of(Role.QA, Role.QSO)));

    private final OemSupervisionService oemSupervision;
    private final OemChangeService oemChanges;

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
        for (com.cosmetic.scm.oemsupervision.OemSupervisionService.PlanView p : oemSupervision.overduePlans()) {
            todos.add(new Todo("OEM_SUPERVISION_PLAN_DUE", "年度监督计划到期未执行", "warn", p.factoryName(),
                    p.planYear() + "-" + String.format("%02d", p.plannedMonth()),
                    p.methodLabel() + "（风险等级 " + p.riskLevel() + "）", "/oem-supervision?tab=plans"));
        }
        for (com.cosmetic.scm.oemsupervision.OemSupervisionService.RecordView r : oemSupervision.repliedPendingRecords()) {
            todos.add(new Todo("OEM_SUPERVISION_REPLIED", "受托厂已回复监督整改待核查", "warn", r.factoryName(), r.supervisionNo(),
                    r.supervisedOn() + " " + r.methodLabel() + "，请核查受托厂整改回复并推进闭环", "/oem-supervision"));
        }
        // 受托厂条件变化（检查要点第 10 项）：待评估的；停止委托后还有没完工的委托单
        for (OemChangeService.ChangeView c : oemChanges.byStatus(com.cosmetic.scm.domain.OemChangeStatus.PENDING)) {
            todos.add(new Todo("OEM_CHANGE_ASSESS", "受托厂条件变化待评估", "warn", c.factoryName(), c.changeNo(), c.foundOn() + " 发现，" + c.typeLabels(),
                    "/oem-supervision?tab=changes"));
        }
        for (OemChangeService.ChangeView c : oemChanges.byStatus(com.cosmetic.scm.domain.OemChangeStatus.STOPPED)) {
            if (!c.openOrders().isEmpty()) {
                todos.add(new Todo("OEM_STOPPED_ORDERS", "停止委托的受托厂还有没完成的委托单", "bad", c.factoryName(), c.changeNo(),
                        "委托单 " + String.join("、", c.openOrders()) + "。处理安排：" + c.ordersPlan(), "/oem-supervision?tab=changes"));
            }
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
