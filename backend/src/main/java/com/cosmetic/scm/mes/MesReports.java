package com.cosmetic.scm.mes;

import static com.cosmetic.scm.report.ReportTable.row;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ClearancePhase;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.RoutingStatus;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** MES 生产执行导出报表（batch-records、ipc-exceptions、equipment-maintenance、routings）。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class MesReports {

    private final MfgOrderRepository orders;
    private final BatchRecordStepRepository steps;
    private final BatchRecordStepIpcRepository stepIpcs;
    private final LineClearanceRepository clearances;
    private final EquipmentRepository equipment;
    private final EquipmentMaintenanceRepository maintenance;
    private final RoutingVersionRepository routingVersions;
    private final RoutingStepRepository routingSteps;
    private final RoutingStepIpcRepository routingStepIpcs;
    private final DeviationRepository deviations;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Bean
    ReportDefinition batchRecordsExport() {
        return ReportDefinition.of("batch-records", this::batchRecordsReport);
    }

    @Bean
    ReportDefinition ipcExceptionsExport() {
        return ReportDefinition.of("ipc-exceptions", (from, to) -> ipcExceptionsReport());
    }

    @Bean
    ReportDefinition equipmentMaintenanceExport() {
        return ReportDefinition.of("equipment-maintenance", this::equipmentMaintenanceReport);
    }

    @Bean
    ReportDefinition routingsExport() {
        return ReportDefinition.of("routings", (from, to) -> routingsReport());
    }

    private ReportTable batchRecordsReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusYears(1) : from;
        List<MfgOrder> mos = orders.findByMoTypeAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                MoType.OWN, f.atStartOfDay(), t.plusDays(1).atStartOfDay());
        List<Long> moIds = mos.stream().map(MfgOrder::getId).toList();
        Map<Long, List<BatchRecordStep>> stepsByMo = moIds.isEmpty() ? Map.of()
                : steps.findByMoIdInOrderByMoIdAscStepNoAsc(moIds).stream().collect(Collectors.groupingBy(BatchRecordStep::getMoId));
        Map<Long, List<LineClearance>> clByMo = moIds.isEmpty() ? Map.of()
                : clearances.findByMoIdInAndVoidedAtIsNull(moIds).stream().collect(Collectors.groupingBy(LineClearance::getMoId));
        Map<Long, Batch> outBatches = batches.findAllById(
                mos.stream().map(MfgOrder::getOutBatchId).filter(Objects::nonNull).toList()
        ).stream().collect(Collectors.toMap(Batch::getId, b -> b));
        List<List<Object>> rows = new ArrayList<>();
        for (MfgOrder mo : mos) {
            Item fg = lookup.item(mo.getFgItemId());
            List<BatchRecordStep> ms = stepsByMo.getOrDefault(mo.getId(), List.of());
            List<LineClearance> mcs = clByMo.getOrDefault(mo.getId(), List.of());
            LineClearance before = mcs.stream().filter(c -> c.getPhase() == ClearancePhase.BEFORE).findFirst().orElse(null);
            LineClearance after = mcs.stream().filter(c -> c.getPhase() == ClearancePhase.AFTER).findFirst().orElse(null);
            long done = ms.stream().filter(s -> s.getStatus() != com.cosmetic.scm.domain.StepStatus.PENDING).count();
            long ipcFail = ms.stream().filter(s -> Boolean.FALSE.equals(s.getIpcPass())).count();
            Batch out = mo.getOutBatchId() == null ? null : outBatches.get(mo.getOutBatchId());
            rows.add(row(mo.getMoNo(), fg.getCode(), fg.getName(), mo.getStatus().getLabel(),
                    mo.getPlannedQty(), mo.getActualQty(), fg.getUnit(),
                    out == null ? "" : out.getBatchNo(), out == null ? "" : out.getStatus().getLabel(),
                    before == null ? "" : before.getArea(),
                    before == null ? "" : before.getSignedAt(),
                    after == null ? "" : after.getSignedAt(),
                    done + "/" + ms.size(), ipcFail, mo.getCreatedAt()));
        }
        return new ReportTable("批生产记录台账", List.of("工单号", "成品编码", "成品名称", "工单状态",
                "计划产量", "实际产量", "单位", "成品批号", "批次状态", "生产区域", "开工前清场时间", "完工后清场时间",
                "工序进度", "IPC异常工序数", "制单时间"), rows);
    }

    private ReportTable ipcExceptionsReport() {
        List<List<Object>> rows = new ArrayList<>();
        List<BatchRecordStep> failedSteps = steps.findByIpcPassFalseOrderByIdDesc();
        List<BatchRecordStepIpc> failedItems = stepIpcs.findByIpcPassFalseOrderByIdDesc();
        Map<Long, BatchRecordStep> extraStepMap = failedItems.isEmpty() ? Map.of()
                : steps.findAllById(failedItems.stream().map(BatchRecordStepIpc::getStepId).distinct().toList()).stream()
                .collect(Collectors.toMap(BatchRecordStep::getId, s -> s));
        List<Long> allMoIds = new ArrayList<>();
        failedSteps.forEach(s -> allMoIds.add(s.getMoId()));
        extraStepMap.values().forEach(s -> allMoIds.add(s.getMoId()));
        Map<Long, MfgOrder> moMap = allMoIds.isEmpty() ? Map.of()
                : orders.findAllById(allMoIds.stream().distinct().toList()).stream().collect(Collectors.toMap(MfgOrder::getId, m -> m));
        List<Long> devIds = new ArrayList<>();
        failedSteps.stream().map(BatchRecordStep::getDeviationId).filter(Objects::nonNull).forEach(devIds::add);
        failedItems.stream().map(BatchRecordStepIpc::getDeviationId).filter(Objects::nonNull).forEach(devIds::add);
        Map<Long, Deviation> devMap = devIds.isEmpty() ? Map.of()
                : deviations.findAllById(devIds.stream().distinct().toList()).stream().collect(Collectors.toMap(Deviation::getId, d -> d));

        for (BatchRecordStep s : failedSteps) {
            if (s.getIpcName() == null) continue; // 多参数异常由子表输出
            MfgOrder mo = moMap.get(s.getMoId());
            Item fg = mo == null ? null : lookup.item(mo.getFgItemId());
            Deviation d = s.getDeviationId() == null ? null : devMap.get(s.getDeviationId());
            rows.add(row(mo == null ? "" : mo.getMoNo(), fg == null ? "" : fg.getName(),
                    s.getStepNo(), s.getName(), s.getIpcName(), "定量",
                    s.getIpcValue(), s.getIpcMin(), s.getIpcMax(), s.getIpcUnit(),
                    s.getOperator(), s.getDoneAt(), s.getNote(),
                    d == null ? "" : d.getDeviationNo(), d == null ? "" : d.getStatus().getLabel()));
        }
        for (BatchRecordStepIpc i : failedItems) {
            BatchRecordStep s = extraStepMap.get(i.getStepId());
            MfgOrder mo = s == null ? null : moMap.get(s.getMoId());
            Item fg = mo == null ? null : lookup.item(mo.getFgItemId());
            Deviation d = i.getDeviationId() == null ? null : devMap.get(i.getDeviationId());
            rows.add(row(mo == null ? "" : mo.getMoNo(), fg == null ? "" : fg.getName(),
                    s == null ? "" : s.getStepNo(), s == null ? "" : s.getName(), i.getName(),
                    "QUALITATIVE".equals(i.getValueType()) ? "定性" : "定量",
                    "QUALITATIVE".equals(i.getValueType()) ? (i.getTextValue() == null ? "不合格" : i.getTextValue()) : i.getIpcValue(),
                    i.getIpcMin(), i.getIpcMax(), i.getIpcUnit(),
                    s == null ? "" : s.getOperator(), s == null ? "" : s.getDoneAt(), s == null ? "" : s.getNote(),
                    d == null ? "" : d.getDeviationNo(), d == null ? "" : d.getStatus().getLabel()));
        }
        return new ReportTable("过程检验超限汇总", List.of("工单号", "成品名称", "工序号", "工序名称", "检验项目", "类型",
                "实测值/结果", "下限", "上限", "单位", "操作人", "执行时间", "现场说明", "关联偏差", "偏差状态"), rows);
    }

    private ReportTable equipmentMaintenanceReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusYears(1) : from;
        Map<Long, Equipment> eqMap = equipment.findAll().stream().collect(Collectors.toMap(Equipment::getId, e -> e));
        List<List<Object>> rows = new ArrayList<>();
        maintenance.findAllByOrderByRecordDateDescIdDesc().stream()
                .filter(m -> !m.getRecordDate().isBefore(f) && !m.getRecordDate().isAfter(t))
                .forEach(m -> {
                    Equipment e = eqMap.get(m.getEquipmentId());
                    String kindLabel = switch (m.getKind()) {
                        case "PM" -> "预防性维护";
                        case "REPAIR" -> "维修记录";
                        case "CLEAN" -> "清洁消毒";
                        default -> m.getKind();
                    };
                    rows.add(row(e == null ? "" : e.getCode(), e == null ? "" : e.getName(), e == null ? "" : e.getLocation(),
                            kindLabel, m.getRecordDate(), m.getNextDue(), "PASS".equals(m.getResult()) ? "合格" : "不合格",
                            m.getPerformer(), m.getVerifiedBy(), m.getContent(), m.getCreatedBy(), m.getCreatedAt()));
                });
        return new ReportTable("设备维护清洁台账", List.of("设备编号", "设备名称", "安装位置", "记录类型", "实施日期", "下次到期日",
                "结果", "实施人", "复核人", "内容说明", "录入人", "录入时间"), rows);
    }

    private ReportTable routingsReport() {
        List<RoutingVersion> effective = routingVersions.findByStatusOrderById(RoutingStatus.EFFECTIVE);
        if (effective.isEmpty()) {
            return new ReportTable("现行工艺路线清单", List.of("成品编码", "成品名称", "版本号", "签批人", "签批时间",
                    "工序号", "工序名称", "关键工序", "须记录设备", "配制段", "过程检验", "操作要求"), List.of());
        }
        Map<Long, List<RoutingStep>> stepsByVer = routingSteps.findByVersionIdInOrderByStepNo(
                effective.stream().map(RoutingVersion::getId).toList()).stream().collect(Collectors.groupingBy(RoutingStep::getVersionId));
        List<Long> allStepIds = stepsByVer.values().stream().flatMap(List::stream).map(RoutingStep::getId).toList();
        Map<Long, List<RoutingStepIpc>> ipcsByStep = allStepIds.isEmpty() ? Map.of()
                : routingStepIpcs.findByRoutingStepIdInOrderBySeqNoAsc(allStepIds).stream().collect(Collectors.groupingBy(RoutingStepIpc::getRoutingStepId));
        List<List<Object>> rows = new ArrayList<>();
        for (RoutingVersion v : effective) {
            Item fg = lookup.item(v.getFgItemId());
            for (RoutingStep s : stepsByVer.getOrDefault(v.getId(), List.of())) {
                List<RoutingStepIpc> ipcs = ipcsByStep.getOrDefault(s.getId(), List.of());
                String ipcText;
                if (!ipcs.isEmpty()) {
                    ipcText = ipcs.stream().map(i -> "QUALITATIVE".equals(i.getValueType())
                            ? i.getName() + "（定性：" + (i.getExpectedText() == null ? "合格" : i.getExpectedText()) + "）"
                            : i.getName() + " " + (i.getIpcMin() == null ? "" : i.getIpcMin().stripTrailingZeros().toPlainString())
                                    + "–" + (i.getIpcMax() == null ? "" : i.getIpcMax().stripTrailingZeros().toPlainString())
                                    + (i.getIpcUnit() == null ? "" : " " + i.getIpcUnit())).collect(Collectors.joining("；"));
                } else if (s.getIpcName() != null) {
                    ipcText = s.getIpcName() + " " + (s.getIpcMin() == null ? "" : s.getIpcMin().stripTrailingZeros().toPlainString())
                            + "–" + (s.getIpcMax() == null ? "" : s.getIpcMax().stripTrailingZeros().toPlainString())
                            + (s.getIpcUnit() == null ? "" : " " + s.getIpcUnit());
                } else {
                    ipcText = "";
                }
                rows.add(row(fg.getCode(), fg.getName(), "V" + v.getVersionNo(), v.getDecidedBy(), v.getDecidedAt(),
                        s.getStepNo(), s.getName(), s.isCritical() ? "是" : "否", s.isRequiresEquipment() ? "是" : "否",
                        s.isBulkStep() ? "配制" : "灌装/整单", ipcText, s.getInstruction()));
            }
        }
        return new ReportTable("现行工艺路线清单", List.of("成品编码", "成品名称", "版本号", "签批人", "签批时间",
                "工序号", "工序名称", "关键工序", "须记录设备", "分段", "过程检验", "操作要求"), rows);
    }
}
