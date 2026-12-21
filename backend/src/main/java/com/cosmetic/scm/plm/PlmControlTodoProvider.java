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

/** 总览待办：受控文件复审和纸质副本回收、变更控制、新品项目。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(700)
@RequiredArgsConstructor
public class PlmControlTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("DOC_REVIEW", Set.of(Role.QA, Role.QSO)),
            Map.entry("DOC_COPY_RETRIEVE", Set.of(Role.QA, Role.QSO)),
            Map.entry("CHANGE_ASSESS", Set.of(Role.QA, Role.QSO)),
            Map.entry("CHANGE_APPROVE", Set.of(Role.QSO)),
            Map.entry("CHANGE_CLOSE", Set.of(Role.QSO)),
            Map.entry("CHANGE_ACTION", Set.of(Role.QA, Role.QSO)),
            Map.entry("NPD_PROPOSED", Set.of(Role.ADMIN)),
            Map.entry("NPD_LAUNCH", Set.of(Role.QSO)),
            Map.entry("NPD_LATE", Set.of(Role.MASTER_DATA)));

    private final DocControlService docControl;
    private final ChangeService changeControl;
    private final NpdService npd;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        java.time.LocalDate today = time.today();
        List<Todo> todos = new ArrayList<>();
        for (com.cosmetic.scm.plm.DocControlService.DocRow d : docControl.reviewDue()) {
            todos.add(new Todo("DOC_REVIEW", d.reviewOverdue() ? "受控文件复审已超期" : "受控文件复审快到期", d.reviewOverdue() ? "bad" : "warn", d.title(), d.docCode(), "复审期限 " + d.reviewDue(), "/docs"));
        }
        for (com.cosmetic.scm.plm.DocControlService.DocRow d : docControl.copiesToRetrieve()) {
            todos.add(new Todo("DOC_COPY_RETRIEVE", d.retrieveOverdue() ? "纸质受控文件回收已超期" : "纸质受控文件待回收", d.retrieveOverdue() ? "bad" : "warn", d.title(), d.docCode(),
                    d.copiesToRetrieve() + " 份旧版或已作废的纸质副本要收回，期限 " + d.retrieveDue(), "/docs"));
        }
        for (com.cosmetic.scm.plm.ChangeService.ChangeRow c : changeControl.byStatus(com.cosmetic.scm.domain.ChangeStatus.SUBMITTED)) {
            todos.add(new Todo("CHANGE_ASSESS", "变更待评估", "warn", c.title(), c.changeNo(), c.changeTypeLabel() + "，" + c.createdBy() + " 提出", "/changes"));
        }
        for (com.cosmetic.scm.plm.ChangeService.ChangeRow c : changeControl.byStatus(com.cosmetic.scm.domain.ChangeStatus.ASSESSED)) {
            todos.add(new Todo("CHANGE_APPROVE", "变更待批准", "warn", c.title(), c.changeNo(), "风险" + c.riskLabel() + "，" + c.actionsTotal() + " 项行动", "/changes"));
        }
        for (com.cosmetic.scm.plm.ChangeService.ChangeRow c : changeControl.byStatus(com.cosmetic.scm.domain.ChangeStatus.APPROVED)) {
            if (c.actionsOpen() == 0) {
                todos.add(new Todo("CHANGE_CLOSE", "变更待关闭", "info", c.title(), c.changeNo(), "行动都完成了，请确认效果后关闭", "/changes"));
            } else if (c.actionsOverdue() > 0) {
                todos.add(new Todo("CHANGE_ACTION", "变更行动超期", "bad", c.title(), c.changeNo(), c.actionsOverdue() + " 项行动超过期限没完成", "/changes"));
            }
        }
        for (com.cosmetic.scm.plm.NpdService.ProjectRow p : npd.byStatus(com.cosmetic.scm.domain.NpdStatus.PROPOSED)) {
            todos.add(new Todo("NPD_PROPOSED", "新品立项待批准", "info", p.name(), p.projectNo(), p.category() + "，计划 " + p.targetLaunch() + " 上市", "/npd"));
        }
        for (com.cosmetic.scm.plm.NpdService.ProjectRow p : npd.byStatus(com.cosmetic.scm.domain.NpdStatus.LAUNCH_REVIEW)) {
            todos.add(new Todo("NPD_LAUNCH", "新品上市待批准", "warn", p.name(), p.projectNo(), "上市检查已通过，请质量安全负责人批准", "/npd"));
        }
        for (com.cosmetic.scm.plm.NpdService.ProjectRow p : npd.late(today)) {
            todos.add(new Todo("NPD_LATE", "新品超过计划上市日期", "info", p.name(), p.projectNo(), "计划 " + p.targetLaunch() + "，现在" + p.statusLabel(), "/npd"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
