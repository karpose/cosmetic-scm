package com.cosmetic.scm.approvedlist;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.approvedlist.ApprovedMaterialService.BatchSourceView;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.GapRow;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.ApprovedMaterialStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule.State;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：名录待签批、买过的物料没列入名录、待检批次的来源和名录对不上。 */
@Component
@Order(920)
@RequiredArgsConstructor
public class ApprovedMaterialTodoProvider implements TodoProvider {

    private static final String LINK = "/qms?tab=approved";

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "APPROVED_MATERIAL_SIGN", Set.of(Role.QSO),
            "APPROVED_MATERIAL_GAP", Set.of(Role.PURCHASE, Role.QA),
            "APPROVED_MATERIAL_BATCH", Set.of(Role.QA, Role.QSO));

    private final ApprovedMaterialRepository entries;
    private final ApprovedMaterialService service;
    private final PartnerRepository partners;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 批量导入后会有很多条，按供应商合成一条
        List<Object[]> pending = entries.countBySupplier(ApprovedMaterialStatus.PENDING);
        if (!pending.isEmpty()) {
            Map<Long, Partner> pm = partners.findAllById(pending.stream().map(r -> (Long) r[0]).toList()).stream()
                    .collect(java.util.stream.Collectors.toMap(Partner::getId, p -> p));
            for (Object[] r : pending) {
                Partner p = pm.get((Long) r[0]);
                todos.add(new Todo("APPROVED_MATERIAL_SIGN", "合格物料供应商待签批", "warn", p.getName(), p.getCode(), r[1] + " 条名录待签批", LINK));
            }
        }
        List<GapRow> gaps = service.gaps();
        if (!gaps.isEmpty()) {
            long open = gaps.stream().filter(g -> g.openPos() > 0).count();
            todos.add(new Todo("APPROVED_MATERIAL_GAP", "买过的物料没列入合格名录", "info", gaps.size() + " 种来源", "—",
                    open == 0 ? "近一年下过采购单" : "其中 " + open + " 种还有没收齐的采购单", LINK));
        }
        // 整个来源都没进名录的在上一条里，这里只列“有名录但对不上”的
        for (BatchSourceView b : service.quarantine()) {
            if (b.state() == State.MAKER_UNKNOWN || b.state() == State.OTHER_MAKER || b.state() == State.REMOVED) {
                todos.add(new Todo("APPROVED_MATERIAL_BATCH", "待检批次的来源和名录对不上", "warn", b.itemName(), b.batchNo(), b.stateLabel(), "/quality"));
            }
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
