package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：原料资料待签批、要维护备案信息、在用原料没有资料。所有内部岗位都能看到，文字里不写组成。 */
@Component
@Order(15)
@RequiredArgsConstructor
public class RawMaterialTodoProvider implements TodoProvider {

    private static final String LINK = "/compliance?tab=materials";

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("RAW_MATERIAL_APPROVE", Set.of(Role.QSO)),
            Map.entry("RAW_MATERIAL_FILING", Set.of(Role.QA, Role.QSO)),
            Map.entry("RAW_MATERIAL_MISSING", Set.of(Role.MASTER_DATA, Role.PURCHASE, Role.QA)));

    private final RawMaterialService service;
    private final RawMaterialUsage usage;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (RawMaterialService.ProfileView p : service.pending()) {
            todos.add(new Todo("RAW_MATERIAL_APPROVE", "原料资料待签批", "warn", p.itemName(), p.profileNo(), "生产商 " + p.makerName(), LINK));
        }
        for (RawMaterialService.ProfileView p : service.filingPending()) {
            todos.add(new Todo("RAW_MATERIAL_FILING", "原料来源变了，要维护备案信息", "warn", p.itemName(), p.profileNo(), "已备案的成品 " + p.filingProducts(), LINK));
        }
        // 上线初期会有很多，只算一条总数
        int missing = usage.missing().size();
        if (missing > 0) {
            todos.add(new Todo("RAW_MATERIAL_MISSING", "在用原料没有签批的资料", "info", missing + " 种原料", "—", "缺生产商、组成或安全信息文件", LINK));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
