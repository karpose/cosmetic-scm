package com.cosmetic.scm.settlement;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.PrepaymentStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.master.MasterLookup;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：预付款待审批、待付款，单子结束后还有余额。总览所有内部岗位都能看，不带金额。 */
@Component
@Order(919)
@RequiredArgsConstructor
public class PrepaymentTodoProvider implements TodoProvider {

    private static final String PAGE = "/settlement?tab=prepayments";

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "PREPAYMENT_APPROVE", Set.of(Role.FINANCE),
            "PREPAYMENT_PAY", Set.of(Role.FINANCE),
            "PREPAYMENT_VOID", Set.of(Role.PURCHASE),
            "PREPAYMENT_LEFT", Set.of(Role.PURCHASE, Role.FINANCE));

    private final SupplierPrepaymentRepository prepayments;
    private final PrepaymentOrders orders;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        LocalDate today = time.today();
        List<SupplierPrepayment> waiting = new ArrayList<>(prepayments.findByStatusOrderById(PrepaymentStatus.PENDING));
        waiting.addAll(prepayments.findByStatusOrderById(PrepaymentStatus.APPROVED));
        Map<String, PrepaymentOrders.Order> byKey = orders.of(waiting);
        for (SupplierPrepayment p : waiting) {
            PrepaymentOrders.Order o = byKey.get(p.orderKey());
            boolean late = p.getDueOn().isBefore(today);
            String due = o.no() + "，约定 " + p.getDueOn() + " 付款" + (late ? "，已过期" : "");
            if (o.blocked() != null) {
                out.add(todo("PREPAYMENT_VOID", "预付款不用付了，请作废", "warn", p, o.blocked()));
            } else if (p.getStatus() == PrepaymentStatus.PENDING) {
                out.add(todo("PREPAYMENT_APPROVE", "预付款待审批", late ? "bad" : "warn", p, due));
            } else {
                out.add(todo("PREPAYMENT_PAY", "预付款待付款", late ? "bad" : "warn", p, due));
            }
        }
        List<SupplierPrepayment> open = prepayments.findWithBalance();
        Set<Long> left = orders.leftOver(open);
        List<SupplierPrepayment> leftOver = open.stream().filter(p -> left.contains(p.getId())).toList();
        Map<String, PrepaymentOrders.Order> ended = orders.of(leftOver);
        for (SupplierPrepayment p : leftOver) {
            PrepaymentOrders.Order o = ended.get(p.orderKey());
            out.add(todo("PREPAYMENT_LEFT", "预付款还有余额", "warn", p, o.no() + " " + o.statusLabel() + "，请抵到这家的其他对账单，或登记对方退回"));
        }
        return out;
    }

    private Todo todo(String kind, String label, String level, SupplierPrepayment p, String note) {
        return new Todo(kind, label, level, lookup.partner(p.getPartnerId()).getName(), p.getPrepayNo(), note, PAGE);
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
