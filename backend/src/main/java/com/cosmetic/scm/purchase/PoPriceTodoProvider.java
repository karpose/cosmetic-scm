package com.cosmetic.scm.purchase;

import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：等签批的采购改价申请。所有内部岗位都能看总览，文字里不写金额。 */
@Component
@Order(910)
@RequiredArgsConstructor
public class PoPriceTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of("PO_PRICE_CHANGE", Set.of(Role.PURCHASE, Role.FINANCE));

    private final PoPriceChangeRepository changes;
    private final PurchaseOrderRepository orders;

    @Override
    public List<Todo> todos() {
        List<PoPriceChange> pending = changes.findByStatusOrderById(PriceChangeStatus.PENDING);
        if (pending.isEmpty()) {
            return List.of();
        }
        Map<Long, String> poNos = orders.findAllById(pending.stream().map(PoPriceChange::getPoId).toList()).stream()
                .collect(java.util.stream.Collectors.toMap(PurchaseOrder::getId, PurchaseOrder::getPoNo));
        return pending.stream().map(c -> new Todo("PO_PRICE_CHANGE", "采购改价待签批", "warn", poNos.get(c.getPoId()),
                poNos.get(c.getPoId()), "高于定标价或协议价，申请人 " + c.getRequestedBy(), "/purchase")).toList();
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
