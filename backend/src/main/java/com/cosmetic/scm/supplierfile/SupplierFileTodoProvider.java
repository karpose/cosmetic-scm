package com.cosmetic.scm.supplierfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.SupplierChangeStatus;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：采购合同待签批、快到期、缺合同，证照到期，供应商变化待评估和待重新审核。 */
@Component
@Order(913)
@RequiredArgsConstructor
public class SupplierFileTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "SUPPLIER_CONTRACT_SIGN", Set.of(Role.QSO),
            "SUPPLIER_CONTRACT_EXPIRING", Set.of(Role.PURCHASE),
            "SUPPLIER_CONTRACT_MISSING", Set.of(Role.PURCHASE),
            "SUPPLIER_LICENSE", Set.of(Role.PURCHASE, Role.QA),
            "SUPPLIER_CHANGE_ASSESS", Set.of(Role.QA, Role.QSO),
            "SUPPLIER_REAUDIT", Set.of(Role.QA, Role.QSO));

    private final SupplierContractService contracts;
    private final SupplierLicenseService licenses;
    private final SupplierChangeService changes;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        contracts.pending().forEach(c -> out.add(new Todo("SUPPLIER_CONTRACT_SIGN", c.kindLabel() + "待签批", "warn", c.supplierName(), c.contractNo(),
                c.title() + "，" + c.submittedBy() + " 提交", "/supplier-files")));
        contracts.expiring().forEach(c -> out.add(new Todo("SUPPLIER_CONTRACT_EXPIRING", c.kindLabel() + "快到期", "warn", c.supplierName(), c.contractNo(),
                c.validTo() + " 到期，请续签", "/supplier-files")));
        contracts.orderingGaps().forEach(g -> out.add(new Todo("SUPPLIER_CONTRACT_MISSING", "供应商缺采购合同", "warn", g.supplierName(), g.supplierCode(),
                g.text(), "/supplier-files")));
        licenses.due().forEach(l -> {
            boolean expired = "EXPIRED".equals(l.state());
            out.add(new Todo("SUPPLIER_LICENSE", expired ? "供应商证照已过期" : "供应商证照快到期", expired ? "bad" : "warn", l.supplierName(), l.licenseNo(),
                    l.typeLabel() + (expired ? "已于 " + l.expiresOn() + " 过期" + (l.required() ? "，不能下单" : "") : " " + l.expiresOn() + " 到期") + "，请向供应商要新证照",
                    "/supplier-files?tab=licenses"));
        });
        changes.open().forEach(c -> out.add(c.status() == SupplierChangeStatus.PENDING
                ? new Todo("SUPPLIER_CHANGE_ASSESS", "供应商条件变化待评估", "warn", c.supplierName(), c.changeNo(), c.foundOn() + " 发现，" + c.typeLabels(), "/supplier-files?tab=changes")
                : new Todo("SUPPLIER_REAUDIT", "供应商要重新审核", "warn", c.supplierName(), c.changeNo(), c.foundOn() + " 发现条件变化，评估为需要重新审核，还没登记审核",
                        "/qms?tab=audits")));
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
