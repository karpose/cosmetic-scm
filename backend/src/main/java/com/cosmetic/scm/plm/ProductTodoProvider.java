package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.StandardStatus;
import com.cosmetic.scm.master.MasterLookup;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：产品执行的标准待签批、没有登记或者和配方、质量标准对不上。所有内部岗位都能看到，不写标准内容。 */
@Component
@Order(28)
@RequiredArgsConstructor
public class ProductTodoProvider implements TodoProvider {

    private static final String LINK = "/formulas?tab=standards";

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "PRODUCT_STANDARD_APPROVE", Set.of(Role.QSO),
            "PRODUCT_STANDARD", Set.of(Role.MASTER_DATA, Role.QA));

    private final ProductStandardRepository standards;
    private final ProductStandards checks;
    private final MasterLookup lookup;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (ProductStandard s : standards.findByStatusOrderById(StandardStatus.PENDING)) {
            var fg = lookup.item(s.getFgItemId());
            todos.add(new Todo("PRODUCT_STANDARD_APPROVE", "产品执行的标准待签批", "warn", fg.getName(), fg.getCode(), "第 " + s.getVersionNo() + " 版", LINK));
        }
        // 上线初期会有很多，只算一条总数
        Map<ProductStandards.State, Long> by = checks.all().stream().collect(Collectors.groupingBy(ProductStandards.Row::state, Collectors.counting()));
        long missing = by.getOrDefault(ProductStandards.State.MISSING, 0L);
        long check = by.getOrDefault(ProductStandards.State.CHECK, 0L);
        if (missing + check > 0) {
            todos.add(new Todo("PRODUCT_STANDARD", "产品执行的标准要处理", check > 0 ? "warn" : "info", (missing + check) + " 个产品", "—",
                    java.util.stream.Stream.of(missing > 0 ? missing + " 个没有登记" : null, check > 0 ? check + " 个和备案、配方或质量标准对不上" : null)
                            .filter(java.util.Objects::nonNull).collect(Collectors.joining("，")), LINK));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
