package com.cosmetic.scm.production;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：等签批的委外加工费改价申请。所有内部岗位都能看总览，文字里不写金额。 */
@Component
@Order(920)
@RequiredArgsConstructor
public class FeeChangeTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of("OEM_FEE_CHANGE", Set.of(Role.PURCHASE, Role.FINANCE));

    private final MoFeeChangeRepository changes;
    private final MfgOrderRepository orders;

    @Override
    public List<Todo> todos() {
        List<MoFeeChange> pending = changes.findByStatusOrderById(PriceChangeStatus.PENDING);
        if (pending.isEmpty()) {
            return List.of();
        }
        Map<Long, String> moNos = orders.findAllById(pending.stream().map(MoFeeChange::getMoId).toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, MfgOrder::getMoNo));
        return pending.stream().map(c -> new Todo("OEM_FEE_CHANGE", "委外加工费改价待签批", "warn", moNos.get(c.getMoId()),
                moNos.get(c.getMoId()), "比原加工费高，申请人 " + c.getRequestedBy(), "/production?tab=orders")).toList();
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
