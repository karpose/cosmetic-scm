package com.cosmetic.scm.sourcing;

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

/** 总览待办：供应商协议价到期（只给有采购价格权限的人看）。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(900)
@RequiredArgsConstructor
public class SupplierPriceTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("PRICE_EXPIRING", Set.of(Role.PURCHASE, Role.FINANCE)));

    private final SupplierPriceService supplierPrices;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        java.time.LocalDate today = time.today();
        List<Todo> todos = new ArrayList<>();
        if (com.cosmetic.scm.security.PriceAccess.allowed()) {
            for (com.cosmetic.scm.sourcing.SupplierPriceService.PriceView p : supplierPrices.expiringSoon(15)) {
                boolean expired = p.validTo().isBefore(today);
                todos.add(new Todo("PRICE_EXPIRING", expired ? "供应商协议价已过期" : "供应商协议价即将到期",
                        expired ? "bad" : "warn", p.supplierName() + " · " + p.itemName(),
                        p.supplierCode() + "/" + p.itemCode(), "有效期至 " + p.validTo(), "/purchase"));
            }
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
