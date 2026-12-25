package com.cosmetic.scm.supplierreturn;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.notify.PortalReminder;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 每天发给供应商门户账号的换货提醒：还没回复到货日期的、到期没到的。没有这两种情况不发。 */
@Component
@RequiredArgsConstructor
public class ReplacementReminder implements PortalReminder {

    private final SupplierReturnRepository returns;
    private final TimeProvider time;

    @Override
    public Role role() {
        return Role.SUPPLIER_PORTAL;
    }

    @Override
    public String subject() {
        return "换货提醒";
    }

    @Override
    public String portal() {
        return "供应商门户";
    }

    @Override
    public List<Todo> items(Long supplierId) {
        LocalDate today = time.today();
        List<Todo> out = new ArrayList<>();
        for (SupplierReturn r : returns.findAwaitingReplacementOf(supplierId, SupplierReturnStatus.DONE)) {
            if (r.getReplacePromisedOn() == null) {
                out.add(new Todo("SUP_REPLACE", "待回复换货", "warn", "退供单", r.getReturnNo(),
                        "期望 " + r.getReplaceExpectedOn() + " 到货，请在门户的「退货」回复换货日期", "/portal/supplier"));
            } else if (r.getReplacePromisedOn().isBefore(today) && r.getReplaceShippedOn() == null) {
                out.add(new Todo("SUP_REPLACE", "换货已过期", "bad", "退供单", r.getReturnNo(),
                        "贵司回复 " + r.getReplacePromisedOn() + " 到货，还没收到", "/portal/supplier"));
            }
        }
        return out;
    }
}
