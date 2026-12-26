package com.cosmetic.scm.mes;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.MaterialReturnStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.production.MaterialReturn;
import com.cosmetic.scm.production.MaterialReturnRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：自产的工艺路线等签批、余料退库等质量部门确认。 */
@Component
@Order(917)
@RequiredArgsConstructor
public class MesTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "ROUTING_APPROVE", Set.of(Role.QSO),
            "MATERIAL_RETURN", Set.of(Role.QA, Role.QSO));

    private final RoutingService routings;
    private final MaterialReturnRepository returns;
    private final MfgOrderRepository orders;

    @Override
    public List<Todo> todos() {
        return Stream.concat(
                routings.pending().stream().map(r -> new Todo("ROUTING_APPROVE", "工艺路线待签批", "warn", r.fgName(), r.fgCode(),
                        "V" + r.versionNo() + "，提交人 " + r.submittedBy() + "：" + r.changeNote(), "/formulas?tab=routing&fg=" + r.fgItemId())),
                returnTodos()).toList();
    }

    /** 按单子合并，不写物料和数量：所有内部岗位都能看总览，数量能推出配方用量。 */
    private Stream<Todo> returnTodos() {
        Map<Long, Long> count = returns.findByStatusOrderById(MaterialReturnStatus.PENDING).stream()
                .collect(Collectors.groupingBy(MaterialReturn::getMoId, java.util.TreeMap::new, Collectors.counting()));
        Map<Long, String> moNos = orders.findAllById(count.keySet()).stream().collect(Collectors.toMap(MfgOrder::getId, MfgOrder::getMoNo));
        return count.entrySet().stream().map(e -> new Todo("MATERIAL_RETURN", "余料退库待确认", "warn", moNos.get(e.getKey()), moNos.get(e.getKey()),
                e.getValue() + " 条退库等质量部门确认，确认前不能做完工后清场", "/production?tab=orders&mo=" + e.getKey()));
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
