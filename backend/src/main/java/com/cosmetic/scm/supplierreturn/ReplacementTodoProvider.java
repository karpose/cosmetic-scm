package com.cosmetic.scm.supplierreturn;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.master.MasterLookup;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：换货到期没到、供应商已经发出等着收货。 */
@Component
@Order(911)
@RequiredArgsConstructor
public class ReplacementTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "REPLACEMENT_LATE", Set.of(Role.PURCHASE),
            "REPLACEMENT_SHIPPED", Set.of(Role.WAREHOUSE, Role.PURCHASE));

    private final SupplierReturnRepository returns;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        LocalDate today = time.today();
        List<Todo> out = new ArrayList<>();
        for (SupplierReturn r : returns.findAwaitingReplacement(SupplierReturnStatus.DONE)) {
            String supplier = lookup.partner(r.getSupplierId()).getName();
            String link = "/supplier-returns?tab=replacements";
            if (r.getReplaceShippedOn() != null) {
                out.add(new Todo("REPLACEMENT_SHIPPED", "换货已发出，待收货", "info", supplier, r.getReturnNo(),
                        r.getReplaceCarrier() + " " + r.getReplaceTrackingNo() + "，预计 " + r.replaceDueOn() + " 到", link));
            }
            if (r.replaceDueOn().isBefore(today)) {
                out.add(new Todo("REPLACEMENT_LATE", "换货到期没到", "bad", supplier, r.getReturnNo(),
                        (r.getReplacePromisedOn() == null ? "期望 " : "供应商答应 ") + r.replaceDueOn() + " 到，请催货或改为不再换货", link));
            }
        }
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
