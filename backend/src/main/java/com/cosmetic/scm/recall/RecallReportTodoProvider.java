package com.cosmetic.scm.recall;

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

/**
 * 总览待办：召回向监管部门报告、受托厂确认停产通知（GMP 第六十三条，检查要点第 24 项）。
 * 其余召回待办（进行中的召回、未通知客户）还在 DashboardService。
 */
@Component
@Order(480)
@RequiredArgsConstructor
public class RecallReportTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("RECALL_REPORT", Set.of(Role.QA, Role.QSO)),
            Map.entry("RECALL_STOP_ACK", Set.of(Role.QA, Role.QSO, Role.PRODUCTION)));

    private final RecallService recalls;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (RecallService.ReportGap g : recalls.reportGaps()) {
            Recall r = g.recall();
            todos.add(g.closed()
                    ? new Todo("RECALL_REPORT", "召回总结未报告", "warn", g.itemName(), r.getRecallNo(),
                            "批号 " + g.batchNo() + "，" + r.getClosedAt().toLocalDate() + " 关闭，还没登记向所在地省级药品监督管理部门报告召回和处理情况",
                            "/quality-events?tab=recalls")
                    : new Todo("RECALL_REPORT", "召回未报告监管部门", "bad", g.itemName(), r.getRecallNo(),
                            "批号 " + g.batchNo() + "，" + r.getOpenedAt().toLocalDate() + " 发起，因产品质量问题召回，还没登记向所在地省级药品监督管理部门的报告",
                            "/quality-events?tab=recalls"));
        }
        for (RecallService.PendingAck a : recalls.pendingAcks()) {
            todos.add(new Todo("RECALL_STOP_ACK", "受托厂未确认停产", "bad", a.itemName(), a.order().getMoNo(),
                    a.factoryName() + " 还没在门户确认召回 " + a.recall().getRecallNo() + " 的停产通知；不用门户的，线下通知后在召回详情登记",
                    "/quality-events?tab=recalls"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
