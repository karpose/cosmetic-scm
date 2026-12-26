package com.cosmetic.scm.purchase;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.RequestStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.purchase.PurchaseRequestService.LineView;
import com.cosmetic.scm.purchase.PurchaseRequestService.RequestView;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：待批准、批准后还没下单、退回给申请人的采购申请。总览所有内部岗位都能看，不写数量（能推出配方用量）。 */
@Component
@Order(909)
@RequiredArgsConstructor
public class PurchaseRequestTodoProvider implements TodoProvider {

    private static final String LINK = "/purchase?tab=requests";
    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "PURCHASE_REQUEST_APPROVE", Set.of(Role.PURCHASE),
            "PURCHASE_REQUEST_ORDER", Set.of(Role.PURCHASE),
            "PURCHASE_REQUEST_RETURNED", Set.of(Role.PRODUCTION, Role.WAREHOUSE, Role.QA, Role.QSO));

    private final PurchaseRequestService requests;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        LocalDate today = time.today();
        for (RequestView r : requests.unfinished()) {
            String level = r.neededBy().isBefore(today) ? "bad" : "warn";
            String when = r.requestedBy() + " 申请，" + r.neededBy() + (r.neededBy().isBefore(today) ? " 就要用，已经过了" : " 前要");
            if (r.status() == RequestStatus.PENDING) {
                out.add(new Todo("PURCHASE_REQUEST_APPROVE", "采购申请待批准", level, names(r.lines()), r.requestNo(), when, LINK));
            } else if (r.status() == RequestStatus.RETURNED) {
                out.add(new Todo("PURCHASE_REQUEST_RETURNED", "采购申请被退回", "warn", names(r.lines()), r.requestNo(),
                        r.requestedBy() + " 申请，" + r.decidedBy() + " 退回：" + r.decisionNote(), LINK));
            } else {
                out.add(new Todo("PURCHASE_REQUEST_ORDER", "采购申请待下单", level, names(r.lines().stream().filter(l -> l.remaining().signum() > 0).toList()), r.requestNo(),
                        when + (r.moStopped() ? "，关联的 " + r.moNo() + " 已经结束，先问还要不要买" : ""), LINK));
            }
        }
        return out;
    }

    private static String names(List<LineView> lines) {
        return lines.get(0).itemName() + (lines.size() > 1 ? " 等 " + lines.size() + " 种" : "");
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
