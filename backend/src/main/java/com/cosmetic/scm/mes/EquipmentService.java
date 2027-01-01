package com.cosmetic.scm.mes;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CalibrationResult;
import com.cosmetic.scm.domain.DeviationArea;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.EquipmentStatus;
import com.cosmetic.scm.domain.EquipmentStopKind;
import com.cosmetic.scm.domain.rules.CalibrationRule;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 设备台账与校准。校准过期或停用的设备不能写进批记录（见 MesService）。
 * 到期日和能不能用只看校准日期最近的一次，补登以前的记录不改变现在的状态。
 * 校准不合格时设备自动停用，并生成重大偏差，写明要评估哪一段时间的使用，用过它的工单在校准记录里逐张列出；
 * 系统不自动冻结批次，因为影响范围要人判断。校准不合格停用的，之后校准合格就恢复；人工停用的，只能由质量部门启用。
 */
@Service
@RequiredArgsConstructor
public class EquipmentService {

    /** 校准到期前多少天开始提醒。 */
    public static final int DUE_WARN_DAYS = 30;

    /** 偏差描述里最多写几张工单，全部的在校准记录里查。 */
    private static final int LISTED = 10;

    private final EquipmentRepository equipment;
    private final CalibrationRecordRepository calibrations;
    private final EquipmentMaintenanceRepository maintenance;
    private final BatchRecordStepRepository steps;
    private final BatchRecordStepEquipmentRepository stepEquipment;
    private final MfgOrderRepository orders;
    private final com.cosmetic.scm.inventory.BatchRepository batches;
    private final com.cosmetic.scm.master.MasterLookup lookup;
    private final DeviationService deviations;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record EquipmentReq(@NotBlank(message = "请填写设备编号") @Size(max = 40) String code,
                               @NotBlank(message = "请填写设备名称") @Size(max = 100) String name,
                               @Size(max = 100) String location,
                               boolean needsCalibration,
                               @Min(1) Integer cycleMonths) {
    }

    public record UpdateReq(@NotBlank(message = "请填写设备名称") @Size(max = 100) String name,
                            @Size(max = 100) String location,
                            boolean needsCalibration,
                            @Min(1) Integer cycleMonths) {
    }

    public record CalibrationReq(@NotNull(message = "请选择校准日期") LocalDate calibratedDate,
                                 @NotNull CalibrationResult result,
                                 @Size(max = 60) String certificateNo,
                                 LocalDate nextDue,
                                 @Size(max = 300) String note) {
    }

    public record StopReq(@NotBlank(message = "请填写停用原因") @Size(max = 300) String reason) {
    }

    public record MaintenanceReq(@NotBlank(message = "请选择记录类型（PM/REPAIR/CLEAN）") @Size(max = 20) String kind,
                                 @NotNull(message = "请选择实施日期") LocalDate recordDate,
                                 LocalDate nextDue,
                                 @NotBlank(message = "请填写维保/维修/清洁内容") @Size(max = 1000) String content,
                                 @NotBlank(message = "请填写结果（PASS/FAIL）") @Size(max = 40) String result,
                                 @NotBlank(message = "请填写实施人") @Size(max = 64) String performer,
                                 @Size(max = 64) String verifiedBy) {
    }

    public record MaintenanceView(Long id, Long equipmentId, String kind, String kindLabel,
                                  LocalDate recordDate, LocalDate nextDue, String content, String result,
                                  String performer, String verifiedBy, String createdBy, LocalDateTime createdAt) {
    }

    public record CalibrationView(Long id, LocalDate calibratedDate, CalibrationResult result, String resultLabel,
                                  String certificateNo, LocalDate nextDue, String note, String doneBy, LocalDateTime doneAt,
                                  LocalDate affectedFrom, LocalDate affectedTo) {
    }

    /** 校准不合格要评估的一张工单：评估范围内用过这台设备的工序。 */
    public record AffectedOrder(Long moId, String moNo, String productName, String statusLabel, String outBatchNo, String steps, LocalDate firstUsed, LocalDate lastUsed) {
    }

    /** dueState: NONE（不需校准）/ OK / DUE（快到期）/ OVERDUE；usable：现在能不能写进批记录。 */
    public record EquipmentView(Long id, String code, String name, String location, boolean needsCalibration,
                                Integer cycleMonths, LocalDate nextDue, Long dueDaysLeft, String dueState, EquipmentStatus status,
                                String statusLabel, String stopReason, boolean usable, List<CalibrationView> calibrations) {
    }

    @Transactional(readOnly = true)
    public List<EquipmentView> list() {
        Map<Long, List<CalibrationRecord>> calByEq = calibrations.findAllByOrderByCalibratedDateDescIdDesc().stream()
                .collect(Collectors.groupingBy(CalibrationRecord::getEquipmentId));
        return equipment.findAllByOrderByCode().stream()
                .map(e -> toView(e, calByEq.getOrDefault(e.getId(), List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public List<MaintenanceView> listMaintenance(Long equipmentId) {
        equipment.findById(equipmentId).orElseThrow(() -> BizException.notFound("设备"));
        return maintenance.findByEquipmentIdOrderByRecordDateDescIdDesc(equipmentId).stream().map(this::toMaintenanceView).toList();
    }

    @Transactional
    @LocksFirst
    public MaintenanceView addMaintenance(Long equipmentId, MaintenanceReq req) {
        Equipment e = require(equipmentId);
        String kind = req.kind().trim().toUpperCase();
        if (!List.of("PM", "REPAIR", "CLEAN").contains(kind)) {
            throw new BizException("不支持的记录类型：" + kind + "（可选 PM/REPAIR/CLEAN）");
        }
        String res = req.result().trim().toUpperCase();
        if (!List.of("PASS", "FAIL").contains(res)) {
            throw new BizException("结果仅支持 PASS 或 FAIL");
        }
        if (req.recordDate().isAfter(time.today())) {
            throw new BizException("实施日期不能晚于今天");
        }
        EquipmentMaintenance m = new EquipmentMaintenance();
        m.setEquipmentId(e.getId());
        m.setKind(kind);
        m.setRecordDate(req.recordDate());
        m.setNextDue(req.nextDue());
        m.setContent(req.content().trim());
        m.setResult(res);
        m.setPerformer(req.performer().trim());
        m.setVerifiedBy(req.verifiedBy() == null || req.verifiedBy().isBlank() ? null : req.verifiedBy().trim());
        m.setCreatedBy(currentUser.usernameOrSystem());
        m.setCreatedAt(time.now());
        maintenance.save(m);
        String extra = "";
        if ("FAIL".equals(res)) {
            boolean alreadyManual = e.getStatus() == EquipmentStatus.STOPPED && e.getStopKind() == EquipmentStopKind.MANUAL;
            String reason = maintenanceTypeLabel(kind) + "不合格（" + req.recordDate() + "）";
            if (alreadyManual && e.getStopReason() != null) {
                reason = reason + "；原停用原因：" + e.getStopReason();
            }
            e.setStopReason(reason.length() > 300 ? reason.substring(0, 300) : reason);
            e.setStopKind(alreadyManual ? EquipmentStopKind.MANUAL : EquipmentStopKind.MAINTENANCE);
            e.setStatus(EquipmentStatus.STOPPED);
            equipment.save(e);
            deviations.create(new DeviationService.DeviationReq(req.recordDate(), DeviationArea.PRODUCTION, DeviationLevel.MAJOR, null,
                    e.getName() + "（" + e.getCode() + "）" + maintenanceTypeLabel(kind) + "不合格",
                    "实施人：" + m.getPerformer() + "。情况说明：" + m.getContent(),
                    "设备已自动停用，待维修/复检合格并由质量部门启用后方可重新投入生产", time.today().plusDays(15)));
            extra = "，设备已自动停用并生成重大偏差";
        }
        audit.log("登记设备" + maintenanceTypeLabel(kind), e.getCode(), e.getName() + "，结果：" + ("PASS".equals(res) ? "合格" : "不合格") + extra, m.getContent());
        return toMaintenanceView(m);
    }

    @Transactional
    @LocksFirst
    public EquipmentView update(Long id, UpdateReq req) {
        Equipment e = require(id);
        if (req.needsCalibration() && req.cycleMonths() == null) {
            throw new BizException("需要校准的设备请填写校准周期");
        }
        String oldSummary = e.getName() + (e.getLocation() == null ? "" : "@" + e.getLocation())
                + (e.isNeedsCalibration() ? "（校准周期 " + e.getCycleMonths() + " 月）" : "（不需校准）");
        e.setName(req.name().trim());
        e.setLocation(req.location() == null || req.location().isBlank() ? null : req.location().trim());
        e.setNeedsCalibration(req.needsCalibration());
        e.setCycleMonths(req.needsCalibration() ? req.cycleMonths() : null);
        if (!req.needsCalibration()) {
            e.setNextDue(null);
        }
        equipment.save(e);
        String newSummary = e.getName() + (e.getLocation() == null ? "" : "@" + e.getLocation())
                + (e.isNeedsCalibration() ? "（校准周期 " + e.getCycleMonths() + " 月）" : "（不需校准）");
        audit.log("修改设备档案", e.getCode(), oldSummary + " → " + newSummary);
        return toView(e);
    }

    @Transactional
    public EquipmentView create(EquipmentReq req) {
        if (equipment.existsByCode(req.code().trim())) {
            throw new BizException("设备编号 " + req.code().trim() + " 已存在");
        }
        if (req.needsCalibration() && req.cycleMonths() == null) {
            throw new BizException("需要校准的设备请填写校准周期");
        }
        Equipment e = new Equipment();
        e.setCode(req.code().trim());
        e.setName(req.name().trim());
        e.setLocation(req.location() == null || req.location().isBlank() ? null : req.location().trim());
        e.setNeedsCalibration(req.needsCalibration());
        e.setCycleMonths(req.needsCalibration() ? req.cycleMonths() : null);
        e.setStatus(EquipmentStatus.IN_USE);
        e.setCreatedBy(currentUser.usernameOrSystem());
        e.setCreatedAt(time.now());
        equipment.save(e);
        audit.log("新增设备", e.getCode(), e.getName() + (e.isNeedsCalibration() ? "，校准周期 " + e.getCycleMonths() + " 个月，登记校准后才能用" : "，不需要校准"));
        return toView(e);
    }

    @Transactional
    @LocksFirst
    public EquipmentView calibrate(Long id, CalibrationReq req) {
        Equipment e = require(id);
        if (!e.isNeedsCalibration()) {
            throw new BizException(e.getName() + " 不需要校准");
        }
        if (req.calibratedDate().isAfter(time.today())) {
            throw new BizException("校准日期不能晚于今天");
        }
        boolean pass = req.result() == CalibrationResult.PASS;
        if (pass && (req.certificateNo() == null || req.certificateNo().isBlank())) {
            throw new BizException("校准合格请填写证书或报告编号");
        }
        if (!pass && (req.note() == null || req.note().isBlank())) {
            throw new BizException("校准不合格请写明情况");
        }
        if (pass) {
            CalibrationRule.dueProblem(req.calibratedDate(), e.getCycleMonths(), req.nextDue()).ifPresent(p -> {
                throw new BizException(p);
            });
        }
        LocalDate next = !pass ? null : req.nextDue() != null ? req.nextDue() : CalibrationRule.dueLimit(req.calibratedDate(), e.getCycleMonths());
        CalibrationRecord c = new CalibrationRecord();
        c.setEquipmentId(id);
        c.setCalibratedDate(req.calibratedDate());
        c.setResult(req.result());
        c.setCertificateNo(req.certificateNo() == null || req.certificateNo().isBlank() ? null : req.certificateNo().trim());
        c.setNextDue(next);
        c.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        c.setDoneBy(currentUser.usernameOrSystem());
        c.setDoneAt(time.now());
        calibrations.save(c);
        List<CalibrationRule.Record> all = calibrations.findByEquipmentIdOrderByCalibratedDateDescIdDesc(id).stream()
                .map(x -> new CalibrationRule.Record(x.getId(), x.getCalibratedDate(), x.getResult() == CalibrationResult.PASS)).toList();
        CalibrationRule.Record mine = new CalibrationRule.Record(c.getId(), c.getCalibratedDate(), pass);
        // 补登的旧记录不改变现在的到期日和状态
        boolean latest = CalibrationRule.latest(all).filter(mine::equals).isPresent();
        String effect;
        if (pass) {
            if (latest) {
                e.setNextDue(next);
                if (e.getStatus() == EquipmentStatus.STOPPED && e.getStopKind() == EquipmentStopKind.CALIBRATION) {
                    e.setStatus(EquipmentStatus.IN_USE);
                    e.setStopReason(null);
                    e.setStopKind(null);
                }
            }
            effect = !latest ? "，补登的旧记录，现在的到期日不变" : "，下次 " + next + (e.getStatus() == EquipmentStatus.STOPPED ? "，设备仍停用（" + e.getStopReason() + "），由质量部门启用" : "");
        } else {
            CalibrationRule.Range range = CalibrationRule.affected(all, mine);
            c.setAffectedFrom(range.from());
            c.setAffectedTo(range.to());
            calibrations.save(c);
            if (latest) {
                // 原来就人工停用的，校准合格以后仍要质量部门启用
                boolean manual = e.getStatus() == EquipmentStatus.STOPPED && e.getStopKind() != EquipmentStopKind.CALIBRATION;
                String reason = "校准不合格（" + req.calibratedDate() + "）" + (manual && e.getStopReason() != null ? "；原停用原因：" + e.getStopReason() : "");
                e.setStopReason(reason.length() > 300 ? reason.substring(0, 300) : reason);
                e.setStopKind(manual ? EquipmentStopKind.MANUAL : EquipmentStopKind.CALIBRATION);
                e.setStatus(EquipmentStatus.STOPPED);
            }
            raiseDeviation(e, req, range, latest);
            effect = latest ? "，设备已停用" : "，补登的旧记录，之后校准过，现在的状态不变";
        }
        equipment.save(e);
        audit.log(pass ? "设备校准合格" : "设备校准不合格", e.getCode(), e.getName() + (c.getCertificateNo() == null ? "" : "，证书 " + c.getCertificateNo())
                + effect, c.getNote());
        return toView(e);
    }

    @Transactional
    @LocksFirst
    public EquipmentView stop(Long id, StopReq req) {
        Equipment e = require(id);
        e.setStatus(EquipmentStatus.STOPPED);
        e.setStopReason(req.reason().trim());
        e.setStopKind(EquipmentStopKind.MANUAL);
        equipment.save(e);
        audit.log("停用设备", e.getCode(), e.getName(), e.getStopReason());
        return toView(e);
    }

    /** 最近一次校准不合格的不能直接启用，要先校准合格。 */
    @Transactional
    @LocksFirst
    public EquipmentView resume(Long id) {
        Equipment e = require(id);
        if (e.getStatus() != EquipmentStatus.STOPPED) {
            throw new BizException(e.getName() + " 正在使用中，不用启用");
        }
        calibrations.findByEquipmentIdOrderByCalibratedDateDescIdDesc(id).stream().findFirst()
                .filter(c -> e.isNeedsCalibration() && c.getResult() == CalibrationResult.FAIL).ifPresent(c -> {
                    throw new BizException(e.getName() + " 最近一次校准（" + c.getCalibratedDate() + "）不合格，修好后重新校准、登记合格结果才能启用");
                });
        e.setStatus(EquipmentStatus.IN_USE);
        e.setStopReason(null);
        e.setStopKind(null);
        equipment.save(e);
        audit.log("启用设备", e.getCode(), e.getName());
        return toView(e);
    }

    /** 批记录用：设备现在不能用时返回原因，能用返回 null。 */
    String unusableReason(Equipment e) {
        if (e.getStatus() != EquipmentStatus.IN_USE) {
            return e.getName() + " 已停用" + (e.getStopReason() == null ? "" : "：" + e.getStopReason());
        }
        if (e.isNeedsCalibration()) {
            if (e.getNextDue() == null) {
                return e.getName() + " 还没有校准记录";
            }
            if (e.getNextDue().isBefore(time.today())) {
                return e.getName() + " 的校准已于 " + e.getNextDue() + " 到期";
            }
        }
        return null;
    }

    private void raiseDeviation(Equipment e, CalibrationReq req, CalibrationRule.Range range, boolean stopped) {
        List<AffectedOrder> used = usedIn(e.getId(), range);
        String span = range.from() == null && range.to() == null ? "从来没有合格的校准记录"
                : (range.from() == null ? "" : "从上次合格（" + range.from() + "）起") + (range.to() == null ? "" : "到下次合格（" + range.to() + "）为止");
        String scope = used.isEmpty() ? span + "，没有批记录用过这台设备。"
                : span + "，用过的工单有 " + used.size() + " 张，请逐张评估影响："
                + used.stream().limit(LISTED).map(AffectedOrder::moNo).collect(Collectors.joining("、"))
                + (used.size() > LISTED ? " 等，全部名单在“设备与校准”这条校准记录里" : "") + "。";
        deviations.create(new DeviationService.DeviationReq(req.calibratedDate(), DeviationArea.QC, DeviationLevel.MAJOR, null,
                e.getName() + "（" + e.getCode() + "）校准不合格", scope + "不合格情况：" + req.note().trim(),
                stopped ? "设备已自动停用" : "补登的旧记录，设备之后校准过", time.today().plusDays(15)));
    }

    /** 某次校准不合格要评估的全部工单。 */
    @Transactional(readOnly = true)
    public List<AffectedOrder> affectedOrders(Long equipmentId, Long calibrationId) {
        CalibrationRecord c = calibrations.findById(calibrationId).filter(x -> x.getEquipmentId().equals(equipmentId) && x.getResult() == CalibrationResult.FAIL)
                .orElseThrow(() -> BizException.notFound("不合格的校准记录"));
        return usedIn(equipmentId, new CalibrationRule.Range(c.getAffectedFrom(), c.getAffectedTo()));
    }

    private List<AffectedOrder> usedIn(Long equipmentId, CalibrationRule.Range range) {
        java.util.Set<Long> stepIds = new java.util.LinkedHashSet<>();
        List<BatchRecordStep> matched = new java.util.ArrayList<>();
        for (BatchRecordStep s : steps.findByEquipmentId(equipmentId)) {
            if (stepIds.add(s.getId())) matched.add(s);
        }
        List<Long> extraIds = stepEquipment.findByEquipmentId(equipmentId).stream().map(BatchRecordStepEquipment::getStepId).filter(id -> !stepIds.contains(id)).toList();
        if (!extraIds.isEmpty()) {
            matched.addAll(steps.findAllById(extraIds));
        }
        Map<Long, List<BatchRecordStep>> byOrder = matched.stream()
                .filter(s -> s.getDoneAt() != null && range.covers(s.getDoneAt().toLocalDate()))
                .collect(Collectors.groupingBy(BatchRecordStep::getMoId, java.util.TreeMap::new, Collectors.toList()));
        Map<Long, MfgOrder> found = orders.findAllById(byOrder.keySet()).stream().collect(Collectors.toMap(MfgOrder::getId, m -> m));
        Map<Long, String> outs = batches.findAllById(found.values().stream().map(MfgOrder::getOutBatchId).filter(java.util.Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(com.cosmetic.scm.inventory.Batch::getId, com.cosmetic.scm.inventory.Batch::getBatchNo));
        return byOrder.entrySet().stream().map(x -> {
            MfgOrder m = found.get(x.getKey());
            List<LocalDate> days = x.getValue().stream().map(s -> s.getDoneAt().toLocalDate()).sorted().toList();
            return new AffectedOrder(m.getId(), m.getMoNo(), lookup.item(m.getFgItemId()).getName(), m.getStatus().getLabel(), outs.get(m.getOutBatchId()),
                    x.getValue().stream().map(s -> s.getStepNo() + " " + s.getName()).collect(Collectors.joining("、")), days.get(0), days.get(days.size() - 1));
        }).toList();
    }

    private Equipment require(Long id) {
        return equipment.lockById(id).orElseThrow(() -> BizException.notFound("设备"));
    }

    private EquipmentView toView(Equipment e) {
        return toView(e, calibrations.findByEquipmentIdOrderByCalibratedDateDescIdDesc(e.getId()));
    }

    private EquipmentView toView(Equipment e, List<CalibrationRecord> records) {
        Long days = e.getNextDue() == null ? null : ChronoUnit.DAYS.between(time.today(), e.getNextDue());
        String state = !e.isNeedsCalibration() ? "NONE" : days == null ? "OVERDUE" : days < 0 ? "OVERDUE" : days <= DUE_WARN_DAYS ? "DUE" : "OK";
        List<CalibrationView> history = records.stream()
                .map(c -> new CalibrationView(c.getId(), c.getCalibratedDate(), c.getResult(), c.getResult().getLabel(), c.getCertificateNo(),
                        c.getNextDue(), c.getNote(), c.getDoneBy(), c.getDoneAt(), c.getAffectedFrom(), c.getAffectedTo())).toList();
        return new EquipmentView(e.getId(), e.getCode(), e.getName(), e.getLocation(), e.isNeedsCalibration(), e.getCycleMonths(), e.getNextDue(),
                days, state, e.getStatus(), e.getStatus().getLabel(), e.getStopReason(), unusableReason(e) == null, history);
    }

    private MaintenanceView toMaintenanceView(EquipmentMaintenance m) {
        return new MaintenanceView(m.getId(), m.getEquipmentId(), m.getKind(), maintenanceTypeLabel(m.getKind()),
                m.getRecordDate(), m.getNextDue(), m.getContent(), m.getResult(), m.getPerformer(), m.getVerifiedBy(),
                m.getCreatedBy(), m.getCreatedAt());
    }

    private static String maintenanceTypeLabel(String type) {
        return switch (type) {
            case "PM" -> "预防性维护";
            case "REPAIR" -> "维修记录";
            case "CLEAN" -> "清洁消毒";
            default -> type;
        };
    }
}
