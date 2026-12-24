package com.cosmetic.scm.purchase;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule.Status;
import com.cosmetic.scm.purchase.ReceiptCheckService.RowView;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：待检的来料没有验收记录、验收有不符。 */
@Component
@Order(912)
@RequiredArgsConstructor
public class ReceiptCheckTodoProvider implements TodoProvider {

    private static final String LINK = "/purchase?tab=receipts";
    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "RECEIPT_CHECK", Set.of(Role.WAREHOUSE, Role.PURCHASE),
            "RECEIPT_ISSUE", Set.of(Role.QA, Role.QSO, Role.PURCHASE));

    private final ReceiptCheckService checks;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        List<RowView> pending = checks.pending();
        pending.stream().filter(r -> r.status() == Status.ISSUE).forEach(r -> out.add(new Todo("RECEIPT_ISSUE", "来料验收有不符", "warn",
                r.itemName(), r.batchNo(), r.check().issueNote(), LINK)));
        // 一次收很多行的采购单合成一条
        pending.stream().filter(r -> r.status() == Status.MISSING)
                .collect(Collectors.groupingBy(RowView::poNo, LinkedHashMap::new, Collectors.toList()))
                .forEach((poNo, rows) -> out.add(new Todo("RECEIPT_CHECK", "来料还没登记验收", "info", rows.get(0).supplierName(), poNo,
                        rows.size() + " 批待检来料没有验收记录", LINK)));
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
