package com.cosmetic.scm.purchase;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.PriceChangeStatus;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：等审批的采购单、变更和改价。所有内部岗位都能看总览，文字里不写金额。 */
@Component
@Order(910)
@RequiredArgsConstructor
public class PoPriceTodoProvider implements TodoProvider {

    private static final Set<Role> SIGNERS = Set.of(Role.PURCHASE, Role.FINANCE);
    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "PO_APPROVAL", SIGNERS,
            "PO_CHANGE", SIGNERS,
            "PO_PRICE_CHANGE", SIGNERS,
            "PO_SUPPLIER_REJECTED", Set.of(Role.PURCHASE));

    private final PoPriceChangeRepository changes;
    private final PoChangeRepository poChanges;
    private final PurchaseOrderRepository orders;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        for (PurchaseOrder po : orders.findByApprovalStatusOrderById(PoApproval.PENDING)) {
            out.add(new Todo("PO_APPROVAL", "采购单待审批", "warn", po.getPoNo(), po.getPoNo(),
                    po.getApprovalReason() + "，下单人 " + po.getCreatedBy(), "/purchase"));
        }
        for (PurchaseOrder po : orders.findByStatusInAndSupplierRejectedAtIsNotNullOrderById(List.of(com.cosmetic.scm.domain.PoStatus.OPEN, com.cosmetic.scm.domain.PoStatus.PARTIAL))) {
            out.add(new Todo("PO_SUPPLIER_REJECTED", "供应商已拒单", "danger", po.getPoNo(), po.getPoNo(),
                    "拒单原因：" + po.getSupplierRejectReason(), "/purchase"));
        }
        List<PoChange> pendingChanges = poChanges.findByStatusOrderById(PoChangeStatus.PENDING);
        List<PoPriceChange> pendingPrices = changes.findByStatusOrderById(PriceChangeStatus.PENDING);
        List<Long> ids = Stream.concat(pendingChanges.stream().map(PoChange::getPoId), pendingPrices.stream().map(PoPriceChange::getPoId)).distinct().toList();
        if (ids.isEmpty()) {
            return out;
        }
        Map<Long, PurchaseOrder> pos = orders.findAllById(ids).stream().collect(Collectors.toMap(PurchaseOrder::getId, Function.identity()));
        for (PoChange c : pendingChanges) {
            String no = pos.get(c.getPoId()).getPoNo();
            out.add(new Todo("PO_CHANGE", "采购单变更待审批", "warn", no, no, "改数量或加物料，申请人 " + c.getRequestedBy(), "/purchase"));
        }
        for (PoPriceChange c : pendingPrices) {
            String no = pos.get(c.getPoId()).getPoNo();
            out.add(new Todo("PO_PRICE_CHANGE", "采购改价待签批", "warn", no, no, "超过基准价或审批线，申请人 " + c.getRequestedBy(), "/purchase"));
        }
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
