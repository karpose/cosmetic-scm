package com.cosmetic.scm.mes;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.EquipmentStatus;
import com.cosmetic.scm.domain.MaterialReturnStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.StepStatus;
import com.cosmetic.scm.production.MaterialReturn;
import com.cosmetic.scm.production.MaterialReturnRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：工艺路线签批、余料退库确认、关键工序待复核、批记录更正待签批、报废未清场、自产工单超期、设备维护到期。 */
@Component
@Order(917)
@RequiredArgsConstructor
public class MesTodoProvider implements TodoProvider {

    private static final int MAINT_WARN_DAYS = 14;

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "ROUTING_APPROVE", Set.of(Role.QSO),
            "MATERIAL_RETURN", Set.of(Role.QA, Role.QSO),
            "STEP_REVIEW", Set.of(Role.PRODUCTION, Role.QA, Role.QSO),
            "STEP_CORRECTION", Set.of(Role.QA, Role.QSO),
            "SCRAP_CLEARANCE", Set.of(Role.PRODUCTION, Role.QA, Role.QSO),
            "OWN_MO_OVERDUE", Set.of(Role.PRODUCTION, Role.ADMIN),
            "EQUIPMENT_MAINT", Set.of(Role.PRODUCTION, Role.QA, Role.QSO));

    private final RoutingService routings;
    private final MaterialReturnRepository returns;
    private final MfgOrderRepository orders;
    private final BatchRecordStepRepository steps;
    private final BatchRecordStepCorrectionRepository corrections;
    private final LineClearanceRepository clearances;
    private final EquipmentRepository equipment;
    private final EquipmentMaintenanceRepository maintenance;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        // 1. 工艺路线待签批
        routings.pending().forEach(r -> out.add(new Todo("ROUTING_APPROVE", "工艺路线待签批", "warn", r.fgName(), r.fgCode(),
                "V" + r.versionNo() + "，提交人 " + r.submittedBy() + "：" + r.changeNote(), "/formulas?tab=routing&fg=" + r.fgItemId())));

        // 2. 余料退库待确认（不写物料和数量，保护配方）
        Map<Long, Long> retCount = returns.findByStatusOrderById(MaterialReturnStatus.PENDING).stream()
                .collect(Collectors.groupingBy(MaterialReturn::getMoId, java.util.TreeMap::new, Collectors.counting()));
        if (!retCount.isEmpty()) {
            Map<Long, String> moNos = orders.findAllById(retCount.keySet()).stream().collect(Collectors.toMap(MfgOrder::getId, MfgOrder::getMoNo));
            retCount.forEach((moId, cnt) -> out.add(new Todo("MATERIAL_RETURN", "余料退库待确认", "warn", moNos.get(moId), moNos.get(moId),
                    cnt + " 条退库等质量部门确认，确认前不能做完工后清场", "/production?tab=orders&mo=" + moId)));
        }

        // 3. 关键工序待复核（仅限在产 ISSUED 工单）
        List<BatchRecordStep> doneCritical = steps.findByCriticalTrueAndStatusOrderByIdAsc(StepStatus.DONE);
        if (!doneCritical.isEmpty()) {
            Map<Long, MfgOrder> moMap = orders.findAllById(doneCritical.stream().map(BatchRecordStep::getMoId).distinct().toList()).stream()
                    .filter(m -> m.getStatus() == MoStatus.ISSUED)
                    .collect(Collectors.toMap(MfgOrder::getId, m -> m));
            Map<Long, List<BatchRecordStep>> byMo = doneCritical.stream()
                    .filter(s -> moMap.containsKey(s.getMoId()))
                    .collect(Collectors.groupingBy(BatchRecordStep::getMoId, LinkedHashMap::new, Collectors.toList()));
            byMo.forEach((moId, list) -> {
                MfgOrder m = moMap.get(moId);
                String names = list.stream().map(s -> "第" + s.getStepNo() + "道 " + s.getName()).collect(Collectors.joining("、"));
                out.add(new Todo("STEP_REVIEW", "关键工序待复核", "warn", m.getMoNo(), m.getMoNo(),
                        names + " 已执行，等待他人复核", "/production?tab=orders&mo=" + moId));
            });
        }

        // 4. 批记录更正待签批
        List<BatchRecordStepCorrection> pendingCorr = corrections.findByStatusOrderByIdAsc("PENDING");
        if (!pendingCorr.isEmpty()) {
            Map<Long, Long> corrByMo = pendingCorr.stream()
                    .collect(Collectors.groupingBy(BatchRecordStepCorrection::getMoId, LinkedHashMap::new, Collectors.counting()));
            Map<Long, String> moNos = orders.findAllById(corrByMo.keySet()).stream().collect(Collectors.toMap(MfgOrder::getId, MfgOrder::getMoNo));
            corrByMo.forEach((moId, cnt) -> out.add(new Todo("STEP_CORRECTION", "批记录更正待签批", "warn", moNos.get(moId), moNos.get(moId),
                    cnt + " 条工序记录更正申请待质量部门签批", "/production?tab=orders&mo=" + moId)));
        }

        // 5. 整批报废但未做完工后清场（仍占用生产区域）
        List<LineClearance> scrapUncleared = clearances.findScrappedUncleared();
        if (!scrapUncleared.isEmpty()) {
            Map<Long, String> moNos = orders.findAllById(scrapUncleared.stream().map(LineClearance::getMoId).distinct().toList()).stream()
                    .collect(Collectors.toMap(MfgOrder::getId, MfgOrder::getMoNo));
            scrapUncleared.forEach(c -> out.add(new Todo("SCRAP_CLEARANCE", "报废工单待清场", "danger", moNos.get(c.getMoId()), c.getArea(),
                    "整批报废后尚未完成完工后清场，正占用生产区域 " + c.getArea(), "/production?tab=orders&mo=" + c.getMoId())));
        }

        // 6. 自产工单超期未完工
        LocalDate today = time.today();
        orders.findByMoTypeAndStatusIn(MoType.OWN, List.of(MoStatus.ISSUED)).stream()
                .filter(m -> m.getPlannedDate() != null && m.getPlannedDate().isBefore(today))
                .forEach(m -> {
                    long days = ChronoUnit.DAYS.between(m.getPlannedDate(), today);
                    out.add(new Todo("OWN_MO_OVERDUE", "自产工单超期", "warn", m.getMoNo(), m.getMoNo(),
                            "计划日期 " + m.getPlannedDate() + "，已超期 " + days + " 天仍在生产中", "/production?tab=orders&mo=" + m.getId()));
                });

        // 7. 设备预防性维护/清洁到期提醒（按每台设备×类型取最新一条 nextDue）
        Map<Long, Equipment> eqMap = equipment.findAll().stream()
                .filter(e -> e.getStatus() == EquipmentStatus.IN_USE)
                .collect(Collectors.toMap(Equipment::getId, e -> e));
        if (!eqMap.isEmpty()) {
            Map<String, EquipmentMaintenance> latestByEqKind = new LinkedHashMap<>();
            for (EquipmentMaintenance m : maintenance.findAllByOrderByRecordDateDescIdDesc()) {
                if (!eqMap.containsKey(m.getEquipmentId())) continue;
                latestByEqKind.putIfAbsent(m.getEquipmentId() + "/" + m.getKind(), m);
            }
            latestByEqKind.values().stream()
                    .filter(m -> m.getNextDue() != null && !m.getNextDue().isAfter(today.plusDays(MAINT_WARN_DAYS)))
                    .forEach(m -> {
                        Equipment e = eqMap.get(m.getEquipmentId());
                        long left = ChronoUnit.DAYS.between(today, m.getNextDue());
                        boolean overdue = left < 0;
                        String kindLabel = switch (m.getKind()) {
                            case "PM" -> "预防性维护";
                            case "REPAIR" -> "维修复检";
                            case "CLEAN" -> "清洁消毒";
                            default -> m.getKind();
                        };
                        String detail = overdue ? kindLabel + "已超期 " + (-left) + " 天（到期日 " + m.getNextDue() + "）"
                                : kindLabel + "将于 " + m.getNextDue() + " 到期（剩 " + left + " 天）";
                        out.add(new Todo("EQUIPMENT_MAINT", overdue ? "设备维保已超期" : "设备维保快到期", overdue ? "danger" : "warn",
                                e.getName(), e.getCode(), detail, "/qms?tab=equipment"));
                    });
        }
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
