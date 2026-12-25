package com.cosmetic.scm.keymaterial;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.KeyMaterialStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：关键原料目录待签批、该留样还没留、留样保存期已满。 */
@Component
@Order(922)
@RequiredArgsConstructor
public class KeyMaterialTodoProvider implements TodoProvider {

    private static final String SAMPLES = "/qms?tab=rawSamples";

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "KEY_MATERIAL_SIGN", Set.of(Role.QSO),
            "RAW_SAMPLE_MISSING", Set.of(Role.QA, Role.QSO),
            "RAW_SAMPLE_EXPIRED", Set.of(Role.QA, Role.QSO));

    private final KeyMaterialRepository entries;
    private final RawSampleService samples;
    private final MasterLookup lookup;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        entries.findByStatusOrderById(KeyMaterialStatus.PENDING).forEach(k -> {
            Item i = lookup.item(k.getItemId());
            todos.add(new Todo("KEY_MATERIAL_SIGN", "关键原料目录待签批", "warn", i.getName(), k.getEntryNo(), "登记人 " + k.getCreatedBy(), "/qms?tab=keyMaterials"));
        });
        samples.missing().forEach(m -> todos.add(new Todo("RAW_SAMPLE_MISSING", "关键原料还没留样", "warn", m.itemName(), m.batchNo(),
                m.batchStatusLabel() + "，每批至少留 " + m.minQty().stripTrailingZeros().toPlainString() + " " + m.unit(), SAMPLES)));
        samples.expired().forEach(s -> todos.add(new Todo("RAW_SAMPLE_EXPIRED", "关键原料留样待销毁", "muted", s.itemName(), s.batchNo(),
                "保存期已于 " + s.retainUntil() + " 届满，剩余 " + s.remainingQty().stripTrailingZeros().toPlainString() + " " + s.unit(), SAMPLES)));
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
