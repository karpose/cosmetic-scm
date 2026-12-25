package com.cosmetic.scm.settlement;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.ChargeStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.master.MasterLookup;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：受托厂有异议的扣款，和登记几天还没确认的。总览所有内部岗位都能看，不带金额。 */
@Component
@Order(918)
@RequiredArgsConstructor
public class OemChargeTodoProvider implements TodoProvider {

    /** 登记后几天没确认开始提醒。 */
    static final int CONFIRM_DAYS = 3;

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "OEM_CHARGE_DISPUTE", Set.of(Role.PURCHASE, Role.FINANCE),
            "OEM_CHARGE_CONFIRM", Set.of(Role.PURCHASE));

    private final OemChargeRepository charges;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        LocalDate late = time.today().minusDays(CONFIRM_DAYS);
        return charges.findByStatusInOrderById(List.of(ChargeStatus.PENDING, ChargeStatus.DISPUTED)).stream()
                .filter(c -> c.getStatus() == ChargeStatus.DISPUTED || c.getCreatedAt().toLocalDate().isBefore(late)).map(c -> {
                    String factory = lookup.partner(c.getFactoryId()).getName();
                    return c.getStatus() == ChargeStatus.DISPUTED
                            ? new Todo("OEM_CHARGE_DISPUTE", "受托厂对扣款有异议", "bad", factory, c.getChargeNo(), "请和受托厂协商，谈妥后由对方确认，或作废重新登记", "/settlement?tab=charges")
                            : new Todo("OEM_CHARGE_CONFIRM", "受托厂还没确认扣款", "warn", factory, c.getChargeNo(),
                                    c.getCreatedAt().toLocalDate() + " 登记；不用门户的请登记书面确认", "/settlement?tab=charges");
                }).toList();
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
