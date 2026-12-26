package com.cosmetic.scm.settlement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.FeeStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.master.MasterLookup;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：待审批的杂费，和审批很久还没进对账单的。总览所有内部岗位都能看，不带金额。 */
@Component
@Order(921)
@RequiredArgsConstructor
public class PurchaseFeeTodoProvider implements TodoProvider {

    /** 审批后几天还没对账开始提醒：物流公司、检测机构没有来料，没人会想起来给它生成对账单。 */
    static final int BILL_DAYS = 30;

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "PURCHASE_FEE_APPROVE", Set.of(Role.FINANCE),
            "PURCHASE_FEE_UNBILLED", Set.of(Role.PURCHASE));

    private final PurchaseFeeRepository fees;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        for (PurchaseFee f : fees.findByStatusOrderById(FeeStatus.PENDING)) {
            out.add(new Todo("PURCHASE_FEE_APPROVE", "杂费待审批", "warn", lookup.partner(f.getPartnerId()).getName(), f.getFeeNo(),
                    f.getKind().getLabel() + "，" + f.getCreatedBy() + " 登记", "/settlement?tab=fees"));
        }
        for (PurchaseFee f : fees.findUnbilledBefore(time.today().minusDays(BILL_DAYS).atStartOfDay())) {
            out.add(new Todo("PURCHASE_FEE_UNBILLED", "杂费还没对账", "warn", lookup.partner(f.getPartnerId()).getName(), f.getFeeNo(),
                    f.getKind().getLabel() + "，" + f.getApprovedAt().toLocalDate() + " 已审批，请给这家生成对账单", "/settlement?tab=fees"));
        }
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
