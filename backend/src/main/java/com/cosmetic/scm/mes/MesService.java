package com.cosmetic.scm.mes;

import com.cosmetic.scm.common.QmsPolicies;
import com.cosmetic.scm.common.Qty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ClearancePhase;
import com.cosmetic.scm.domain.MaterialReturnStatus;
import com.cosmetic.scm.domain.MoStage;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.StepStatus;
import com.cosmetic.scm.domain.rules.BatchRecordRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.Capability;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.UserRepository;
import com.cosmetic.scm.staff.HealthCheckRepository;
import com.cosmetic.scm.staff.StaffChecks;
import com.cosmetic.scm.staff.StaffMember;
import com.cosmetic.scm.staff.StaffMemberRepository;
import com.cosmetic.scm.staff.TrainingAttendeeRepository;
import com.cosmetic.scm.storage.EnvExcursion;
import com.cosmetic.scm.storage.EnvExcursionRepository;
import com.cosmetic.scm.storage.EnvRecord;
import com.cosmetic.scm.storage.EnvRecordRepository;
import com.cosmetic.scm.storage.StorageArea;
import com.cosmetic.scm.storage.StorageAreaRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 自产的电子批生产记录。发料时把工艺路线固化到工单上（之后改路线不影响这张单），然后：
 * 开工前清场（校验物料批次状态、区域独占、三项核对） → 称量配料双人复核 → 按顺序执行工序（支持开始/结束时间、多设备、多参数及定性 IPC）
 * → 关键工序他人复核 → 批记录受控更正（划改留痕 + QA/QSO 签批） → 完工后清场 → 才能完工入库。
 * 过程检验超限不阻止继续生产，但自动生成重大偏差：偏差没关闭，这批不能上市放行。
 */
@Service
@RequiredArgsConstructor
public class MesService {

    private final RoutingStepRepository routing;
    private final RoutingStepIpcRepository routingIpcs;
    private final BatchRecordStepRepository steps;
    private final BatchRecordStepIpcRepository stepIpcs;
    private final BatchRecordStepEquipmentRepository stepEquipments;
    private final BatchRecordStepCorrectionRepository corrections;
    private final BatchWeighingCheckRepository weighings;
    private final LineClearanceRepository clearances;
    private final MfgOrderRepository orders;
    private final DeviationService deviationService;
    private final DeviationRepository deviations;
    private final EquipmentRepository equipment;
    private final EquipmentService equipmentService;
    private final RoutingVersionRepository routingVersions;
    private final WorkAreaRepository areas;
    private final WorkAreaService workAreaService;
    private final AttachmentRepository attachments;
    private final UserRepository users;
    private final StaffMemberRepository staffMembers;
    private final HealthCheckRepository healthChecks;
    private final TrainingAttendeeRepository trainingAttendees;
    private final StorageAreaRepository storageAreas;
    private final EnvRecordRepository envRecords;
    private final EnvExcursionRepository envExcursions;
    private final QmsPolicies qmsPolicies;
    private final com.cosmetic.scm.recall.RecallRepository recalls;
    private final com.cosmetic.scm.master.ItemRepository items;
    private final com.cosmetic.scm.production.MfgIssueRepository issues;
    private final com.cosmetic.scm.production.MaterialReturnRepository returns;
    private final com.cosmetic.scm.inventory.BatchRepository batches;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record ClearanceReq(@NotNull ClearancePhase phase,
                               @NotNull(message = "请选择生产区域") Long areaId,
                               @Size(max = 100) String prevProduct,
                               @AssertTrue(message = "请确认上批物料、中间产品已清离现场") boolean materialsCleared,
                               @AssertTrue(message = "请确认设备和工器具已清洁") boolean equipmentCleaned,
                               @AssertTrue(message = "请确认上批文件和标识已清离现场") boolean documentsCleared,
                               @Size(max = 300) String note,
                               @NotBlank(message = "请输入签批密码") String password) {
    }

    public record IpcValueReq(Long ipcItemId, Integer seqNo, @Qty BigDecimal ipcValue,
                              @Size(max = 200) String textValue, Boolean ipcPass) {
    }

    public record StepReq(@Qty BigDecimal ipcValue, @Size(max = 500) String note, Long equipmentId,
                          List<Long> equipmentIds, @Valid List<IpcValueReq> ipcValues, LocalDateTime startedAt) {

        public StepReq(BigDecimal ipcValue, String note, Long equipmentId) {
            this(ipcValue, note, equipmentId, null, null, null);
        }

        public StepReq(BigDecimal ipcValue, String note) {
            this(ipcValue, note, null, null, null, null);
        }
    }

    public record ReviewReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 300) String reason,
                          @NotBlank(message = "请输入签批密码") String password) {
    }

    public record CorrectionReq(@NotBlank(message = "请选择更正字段") @Size(max = 60) String fieldName,
                                @Qty BigDecimal newIpcValue,
                                Boolean newIpcPass,
                                Long ipcItemId,
                                @Size(max = 500) String newValue,
                                @NotBlank(message = "请填写更正原因") @Size(max = 300) String reason) {
    }

    public record CorrectionDecideReq(boolean approve, @Size(max = 300) String note,
                                      @NotBlank(message = "请输入签批密码") String password) {
    }

    public record WeighingReq(@NotNull(message = "请选择发料批次") Long batchId,
                              @NotNull(message = "请填写理论称量数量") @Positive(message = "理论称量数量要大于 0") @Qty BigDecimal theoreticalQty,
                              @NotNull(message = "请填写实际称量数量") @Positive(message = "实际称量数量要大于 0") @Qty BigDecimal actualQty,
                              @Size(max = 300) String note) {
    }

    public record StepIpcView(Long id, int seqNo, String name, String valueType, BigDecimal ipcMin, BigDecimal ipcMax,
                              String ipcUnit, String expectedText, BigDecimal ipcValue, String textValue,
                              Boolean ipcPass, Long deviationId, String deviationNo) {
    }

    public record StepView(Long id, int stepNo, String name, String instruction, boolean critical, String ipcName, BigDecimal ipcMin,
                           BigDecimal ipcMax, String ipcUnit, StepStatus status, String statusLabel, BigDecimal ipcValue,
                           Boolean ipcPass, String note, String operator, String operatorName, LocalDateTime startedAt, LocalDateTime doneAt,
                           String reviewer, LocalDateTime reviewedAt, Long deviationId, String deviationNo,
                           boolean requiresEquipment, String equipmentName, List<String> equipmentNames,
                           List<StepIpcView> ipcs, long attachmentCount) {
    }

    /** voidReason 不为空的是作废过的。 */
    public record ClearanceView(Long id, ClearancePhase phase, String phaseLabel, Long areaId, String area, String prevProduct, String note,
                                boolean materialsCleared, boolean equipmentCleaned, boolean documentsCleared,
                                String signedBy, LocalDateTime signedAt, String voidedBy, String voidedByName, LocalDateTime voidedAt, String voidReason) {
    }

    public record CorrectionView(Long id, Long stepId, int stepNo, String fieldName, String fieldLabel, String oldValue, String newValue,
                                 String reason, String status, String statusLabel, String requestedBy, String requestedByName,
                                 LocalDateTime requestedAt, String decidedBy, String decidedByName, LocalDateTime decidedAt, String decideNote) {
    }

    public record WeighingView(Long id, Long itemId, String itemCode, String itemName, Long batchId, String batchNo,
                               BigDecimal theoreticalQty, BigDecimal actualQty, String unit,
                               String weighedBy, String weighedByName, LocalDateTime weighedAt,
                               String verifiedBy, String verifiedByName, LocalDateTime verifiedAt, String note) {
    }

    public record EnvSample(LocalDateTime recordedAt, BigDecimal temp, BigDecimal rh, boolean inRange, String device) {
    }

    public record EnvSnapshot(Long storageAreaId, String storageAreaName, LocalDate fromDate, LocalDate toDate,
                              int recordCount, int excursionCount, BigDecimal minTemp, BigDecimal maxTemp,
                              BigDecimal minRh, BigDecimal maxRh, List<EnvSample> recent) {
    }

    public record RecordView(Long moId, String moNo, MoStatus moStatus, boolean hasRecord, Integer routingVersionNo,
                             List<StepView> steps, List<ClearanceView> clearances, List<ClearanceView> voided,
                             List<String> missing, List<String> materialProblems,
                             LocalDate firstStepOn, LocalDate lastStepOn,
                             List<CorrectionView> corrections, List<WeighingView> weighings,
                             EnvSnapshot envSnapshot, List<String> healthWarnings) {
    }

    public record WorkbenchOrder(Long moId, String moNo, String fgCode, String fgName, BigDecimal plannedQty, String unit,
                                 LocalDate plannedDate, boolean overdue, String areaName, boolean beforeCleared, boolean afterCleared,
                                 int totalSteps, int doneSteps, int pendingReviewSteps, int pendingCorrections,
                                 int materialProblemCount, String nextAction) {
    }

    public record WorkbenchView(List<WorkAreaService.AreaView> areas, List<WorkbenchOrder> activeOrders,
                                int pendingReviewTotal, int pendingCorrectionTotal, int scrapPendingClearanceTotal) {
    }

    // ---------- 批生产记录 ----------

    /** 自产工单发料前：要有生效的工艺路线，分段生产的要分清工序。没有开关，否则这批没有批生产记录也能一路放行。 */
    @Transactional(readOnly = true)
    public void requireRouting(MfgOrder mo) {
        if (mo.getMoType() == MoType.OWN) {
            routeOf(mo);
        }
    }

    /** 发料时调用：自产工单把工艺路线固化下来（含多参数/定性过程检验项）。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void createRecord(MfgOrder mo) {
        if (mo.getMoType() != MoType.OWN) {
            return;
        }
        List<RoutingStep> route = routeOf(mo);
        mo.setRoutingVersionId(route.get(0).getVersionId());
        Map<Long, List<RoutingStepIpc>> ipcsByRoute = routingIpcs
                .findByRoutingStepIdInOrderBySeqNoAsc(route.stream().map(RoutingStep::getId).toList()).stream()
                .collect(Collectors.groupingBy(RoutingStepIpc::getRoutingStepId));
        for (RoutingStep r : route) {
            BatchRecordStep s = new BatchRecordStep();
            s.setMoId(mo.getId());
            s.setStepNo(r.getStepNo());
            s.setName(r.getName());
            s.setInstruction(r.getInstruction());
            s.setCritical(r.isCritical());
            s.setIpcName(r.getIpcName());
            s.setIpcMin(r.getIpcMin());
            s.setIpcMax(r.getIpcMax());
            s.setIpcUnit(r.getIpcUnit());
            s.setRequiresEquipment(r.isRequiresEquipment());
            s.setStatus(StepStatus.PENDING);
            steps.save(s);
            List<RoutingStepIpc> rIpcs = ipcsByRoute.getOrDefault(r.getId(), List.of());
            for (RoutingStepIpc ri : rIpcs) {
                BatchRecordStepIpc bi = new BatchRecordStepIpc();
                bi.setStepId(s.getId());
                bi.setSeqNo(ri.getSeqNo());
                bi.setName(ri.getName());
                bi.setValueType(ri.getValueType());
                bi.setIpcMin(ri.getIpcMin());
                bi.setIpcMax(ri.getIpcMax());
                bi.setIpcUnit(ri.getIpcUnit());
                bi.setExpectedText(ri.getExpectedText());
                stepIpcs.save(bi);
            }
        }
    }

    /** 分段生产的只带自己这一段。 */
    private List<RoutingStep> routeOf(MfgOrder mo) {
        List<RoutingStep> all = routing.findEffective(mo.getProductId());
        BatchRecordRule.routingProblem(lookup.item(mo.getProductId()).getName(), all.stream().map(RoutingStep::isBulkStep).toList(), mo.getStage()).ifPresent(p -> {
            throw new BizException(p + "，不能发料。请先在“配方与备案 → 工艺路线”里维护并由质量安全负责人签批");
        });
        return mo.getStage() == MoStage.WHOLE ? all : all.stream().filter(r -> r.isBulkStep() == mo.bulk()).toList();
    }

    /** 是否已经开工：清过场或做过工序。开工后不能取消。 */
    @Transactional(readOnly = true)
    public boolean started(Long moId) {
        return clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.BEFORE)
                || steps.findByMoIdOrderByStepNo(moId).stream().anyMatch(s -> s.getStatus() != StepStatus.PENDING);
    }

    /** 完工入库前还缺什么；没有批记录的单子返回空。 */
    @Transactional(readOnly = true)
    public List<String> missing(Long moId) {
        List<BatchRecordStep> list = steps.findByMoIdOrderByStepNo(moId);
        if (list.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        if (!clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.BEFORE)) {
            out.add("开工前清场未确认");
        }
        for (BatchRecordStep s : list) {
            if (s.getStatus() == StepStatus.PENDING) {
                out.add("第 " + s.getStepNo() + " 道工序“" + s.getName() + "”未执行");
            } else if (s.isCritical() && s.getStatus() != StepStatus.REVIEWED) {
                out.add("关键工序“" + s.getName() + "”未复核");
            }
        }
        if (corrections.existsByMoIdAndStatus(moId, "PENDING")) {
            out.add("有批记录更正申请待质量部门签批");
        }
        if (!clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.AFTER)) {
            out.add("完工后清场未确认");
        }
        return out;
    }

    @Transactional(readOnly = true)
    public RecordView record(Long moId) {
        MfgOrder mo = requireMo(moId);
        return toView(mo);
    }

    /** 完工后清场以后，这张单的料不能再动。action 写“补料”“退库”。 */
    @Transactional(readOnly = true)
    public void requireNotCleared(MfgOrder mo, String action) {
        if (clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(mo.getId(), ClearancePhase.AFTER)) {
            throw new BizException(mo.getMoNo() + " 已经做过完工后清场，不能再" + action + "。确实要" + action + "的，由质量部门在批生产记录里作废清场，处理完重新清场");
        }
    }

    /** 自产的产量超出限度：只写说明不够，生成重大偏差，查清原因、关闭以后才能上市放行。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public String raiseYieldDeviation(MfgOrder mo, String problem, String note) {
        return deviationService.createForOrder(mo, lookup.item(mo.getFgItemId()).getName() + " 产量超出物料平衡限度", problem + "。物料平衡说明：" + note).getDeviationNo();
    }

    /** 有工序记录的起止日期；没有批记录的两头都是空。 */
    public record StepDates(LocalDate first, LocalDate last) {
    }

    @Transactional(readOnly = true)
    public StepDates stepDates(Long moId) {
        return dates(steps.findByMoIdOrderByStepNo(moId));
    }

    /**
     * 清场确认。开工前：校验物料批次未冻结/不合格、区域未占用，锁住区域再查。
     * 完工后：工序全部做完、更正签批完成、退料都处理过。整批报废的单子也要清场，工序不用做完。
     */
    @Transactional
    @LocksFirst
    public RecordView clearance(Long moId, ClearanceReq req, AppUser signer) {
        MfgOrder mo = lockMo(moId);
        boolean before = req.phase() == ClearancePhase.BEFORE;
        boolean scrapped = mo.getStatus() == MoStatus.SCRAPPED && !before;
        if (!scrapped) {
            requireIssued(mo);
        }
        WorkArea area = areas.lockById(req.areaId()).orElseThrow(() -> BizException.notFound("生产区域"));
        List<BatchRecordStep> list = requireRecord(mo);
        if (clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(moId, req.phase())) {
            throw new BizException(req.phase().getLabel() + "已确认过");
        }
        String healthWarn = checkOperatorHealth(signer.getUsername());
        String prev = null;
        if (before) {
            requireNotStopped(mo, "开工");
            List<String> matProblems = materialProblems(moId);
            if (!matProblems.isEmpty()) {
                throw new BizException("发料批次存在质量异常，不能开工清场：" + String.join("；", matProblems) + "。请先由质量部门评估或退库替换");
            }
            if (!area.isActive()) {
                throw new BizException("生产区域 " + area.getName() + " 已停用，请选择其他区域");
            }
            List<String> used = clearances.occupiedBy(area.getId(), moId);
            if (!used.isEmpty()) {
                throw new BizException(area.getName() + " 还在做 " + String.join("、", used) + "，那张单完工后清场以后才能在这里开工");
            }
            prev = previousProduct(area).orElse(blankToNull(req.prevProduct()));
        } else {
            LineClearance opened = clearances.findFirstByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.BEFORE)
                    .orElseThrow(() -> new BizException(mo.getMoNo() + " 还没有开工前清场，不用做完工后清场"));
            if (opened.getAreaId() != null && !opened.getAreaId().equals(area.getId())) {
                throw new BizException("开工前清场的是 " + opened.getArea() + "，完工后也要清这个区域");
            }
            boolean allDone = list.stream().allMatch(s -> s.getStatus() == StepStatus.REVIEWED
                    || s.getStatus() == StepStatus.DONE && !s.isCritical());
            if (!allDone && !scrapped) {
                throw new BizException("工序全部执行、关键工序复核后才能做完工后清场");
            }
            if (!scrapped && corrections.existsByMoIdAndStatus(moId, "PENDING")) {
                throw new BizException("还有批记录更正申请待质量部门签批，处理完才能做完工后清场");
            }
            long returning = returns.countByMoIdAndStatus(moId, MaterialReturnStatus.PENDING);
            if (returning > 0) {
                throw new BizException("还有 " + returning + " 条余料退库等质量部门确认，处理完才能做完工后清场");
            }
        }
        LineClearance c = new LineClearance();
        c.setMoId(moId);
        c.setPhase(req.phase());
        c.setAreaId(area.getId());
        c.setArea(area.getName());
        c.setDupKey(moId + "/" + req.phase().name());
        c.setPrevProduct(prev);
        c.setNote(blankToNull(req.note()));
        c.setMaterialsCleared(req.materialsCleared());
        c.setEquipmentCleaned(req.equipmentCleaned());
        c.setDocumentsCleared(req.documentsCleared());
        c.setSignedBy(signer.getDisplayName());
        c.setSignedAt(time.now());
        clearances.save(c);
        audit.log(req.phase().getLabel(), mo.getMoNo(), c.getArea() + (prev == null ? "" : "，上批 " + prev)
                + (scrapped ? "，整批报废后清场" : "") + "，确认人 " + signer.getDisplayName()
                + (healthWarn == null ? "" : "。" + healthWarn), c.getNote());
        return toView(mo);
    }

    /** 开工前清场作废重做：仅在尚未执行任何工序前允许，释放生产区域并可重新选区或取消工单。 */
    @Transactional
    @LocksFirst
    public RecordView voidBeforeClearance(Long moId, VoidReq req, AppUser signer) {
        MfgOrder mo = requireRunning(moId);
        LineClearance c = clearances.findFirstByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.BEFORE)
                .orElseThrow(() -> new BizException(mo.getMoNo() + " 还没有开工前清场"));
        if (clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.AFTER)) {
            throw new BizException(mo.getMoNo() + " 已有完工后清场，不能作废开工前清场");
        }
        boolean anyExecuted = steps.findByMoIdOrderByStepNo(moId).stream().anyMatch(s -> s.getStatus() != StepStatus.PENDING);
        if (anyExecuted) {
            throw new BizException(mo.getMoNo() + " 已有工序执行，不能作废开工前清场");
        }
        c.setDupKey(null);
        c.setVoidedBy(signer.getUsername());
        c.setVoidedAt(time.now());
        c.setVoidReason(req.reason().trim());
        clearances.saveAndFlush(c);
        audit.log("作废开工前清场", mo.getMoNo(), c.getArea() + "，原确认人 " + c.getSignedBy() + "，签批人 " + signer.getDisplayName(), c.getVoidReason());
        return toView(mo);
    }

    /** 完工后清场作废重做：清场以后又发现要补料、退料，或者确认错了。记录保留。 */
    @Transactional
    @LocksFirst
    public RecordView voidFinalClearance(Long moId, VoidReq req, AppUser signer) {
        MfgOrder mo = requireRunning(moId);
        LineClearance c = clearances.findFirstByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.AFTER)
                .orElseThrow(() -> new BizException(mo.getMoNo() + " 还没有完工后清场"));
        if (c.getAreaId() != null) {
            areas.lockById(c.getAreaId());
            List<String> used = clearances.occupiedBy(c.getAreaId(), moId);
            if (!used.isEmpty()) {
                throw new BizException(c.getArea() + " 已经给 " + String.join("、", used) + " 用了，不能作废清场记录；还要处理的请登记偏差");
            }
        }
        c.setDupKey(null);
        c.setVoidedBy(signer.getUsername());
        c.setVoidedAt(time.now());
        c.setVoidReason(req.reason().trim());
        clearances.saveAndFlush(c);
        audit.log("作废完工后清场", mo.getMoNo(), c.getArea() + "，原确认人 " + c.getSignedBy() + "，签批人 " + signer.getDisplayName(), c.getVoidReason());
        return toView(mo);
    }

    /** 记录工序开始时间（可选步骤，便于自动计算工序耗时）。 */
    @Transactional
    @LocksFirst
    public RecordView startStep(Long moId, int stepNo) {
        MfgOrder mo = requireRunning(moId);
        requireNotStopped(mo, "继续生产");
        List<BatchRecordStep> list = requireRecord(mo);
        if (!clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.BEFORE)) {
            throw new BizException("请先完成开工前清场确认");
        }
        BatchRecordStep s = list.stream().filter(x -> x.getStepNo() == stepNo).findFirst()
                .orElseThrow(() -> BizException.notFound("工序"));
        if (s.getStatus() != StepStatus.PENDING) {
            throw new BizException("第 " + stepNo + " 道工序已执行");
        }
        checkOrder(list, stepNo);
        if (s.getStartedAt() == null) {
            s.setStartedAt(time.now());
            steps.save(s);
            audit.log("批记录开始工序", mo.getMoNo(), "第 " + stepNo + " 道：" + s.getName());
        }
        return toView(mo);
    }

    /** 执行一道工序：必须清过场、前面的工序做完（关键工序已复核）。检验超限也记录，并生成偏差。 */
    @Transactional
    @LocksFirst
    public RecordView recordStep(Long moId, int stepNo, StepReq req) {
        MfgOrder mo = requireRunning(moId);
        requireNotStopped(mo, "继续生产");
        List<BatchRecordStep> list = requireRecord(mo);
        if (!clearances.existsByMoIdAndPhaseAndVoidedAtIsNull(moId, ClearancePhase.BEFORE)) {
            throw new BizException("请先完成开工前清场确认");
        }
        BatchRecordStep s = list.stream().filter(x -> x.getStepNo() == stepNo).findFirst()
                .orElseThrow(() -> BizException.notFound("工序"));
        if (s.getStatus() != StepStatus.PENDING) {
            throw new BizException("第 " + stepNo + " 道工序已执行，记录不能修改（如需修正请提交批记录更正申请）");
        }
        checkOrder(list, stepNo);
        String operator = currentUser.usernameOrSystem();
        String healthWarn = checkOperatorHealth(operator);
        StringBuilder detail = new StringBuilder(s.getName());
        LocalDateTime now = time.now();
        if (req.startedAt() != null) {
            if (req.startedAt().isAfter(now)) {
                throw new BizException("工序开始时间不能晚于当前时间");
            }
            s.setStartedAt(req.startedAt());
        }
        // 设备校验（锁设备行，支持多设备；先校验不落库，全部校验通过后再写子表）
        List<Long> boundEqIds = List.of();
        if (s.isRequiresEquipment()) {
            List<Long> eqIds = resolveEquipmentIds(req);
            if (eqIds.isEmpty()) {
                throw new BizException("第 " + stepNo + " 道工序“" + s.getName() + "”请选择使用的设备");
            }
            List<String> eqCodes = new ArrayList<>();
            for (Long eqId : eqIds) {
                Equipment e = equipment.lockById(eqId).orElseThrow(() -> BizException.notFound("设备"));
                String unusable = equipmentService.unusableReason(e);
                if (unusable != null) {
                    throw new BizException(unusable + "，不能用于生产，请换设备或先处理");
                }
                eqCodes.add(e.getCode());
            }
            boundEqIds = eqIds;
            detail.append("，设备 ").append(String.join("、", eqCodes));
        }
        // 过程检验：优先使用多参数/定性子表，否则兼容旧单字段
        List<BatchRecordStepIpc> ipcItems = stepIpcs.findByStepIdOrderBySeqNoAsc(s.getId());
        if (!ipcItems.isEmpty()) {
            Map<Long, IpcValueReq> byId = new HashMap<>();
            Map<Integer, IpcValueReq> bySeq = new HashMap<>();
            if (req.ipcValues() != null) {
                for (IpcValueReq v : req.ipcValues()) {
                    if (v.ipcItemId() != null) byId.put(v.ipcItemId(), v);
                    if (v.seqNo() != null) bySeq.put(v.seqNo(), v);
                }
            }
            boolean allPass = true;
            for (BatchRecordStepIpc item : ipcItems) {
                IpcValueReq v = byId.getOrDefault(item.getId(), bySeq.get(item.getSeqNo()));
                if (v == null) {
                    throw new BizException("请填写过程检验“" + item.getName() + "”的结果");
                }
                boolean pass;
                String measuredDesc;
                if ("QUALITATIVE".equals(item.getValueType())) {
                    if (v.ipcPass() == null) {
                        throw new BizException("请选择定性检验“" + item.getName() + "”是否合格");
                    }
                    pass = v.ipcPass();
                    item.setTextValue(blankToNull(v.textValue()));
                    item.setIpcPass(pass);
                    measuredDesc = (pass ? "合格" : "不合格") + (item.getTextValue() == null ? "" : "（" + item.getTextValue() + "）");
                } else {
                    if (v.ipcValue() == null) {
                        throw new BizException("请填写过程检验“" + item.getName() + "”的实测值");
                    }
                    pass = (item.getIpcMin() == null || v.ipcValue().compareTo(item.getIpcMin()) >= 0)
                            && (item.getIpcMax() == null || v.ipcValue().compareTo(item.getIpcMax()) <= 0);
                    item.setIpcValue(v.ipcValue());
                    item.setIpcPass(pass);
                    measuredDesc = plain(v.ipcValue()) + (item.getIpcUnit() == null ? "" : " " + item.getIpcUnit()) + (pass ? "" : "（超限）");
                }
                detail.append("，").append(item.getName()).append(" ").append(measuredDesc);
                if (!pass) {
                    allPass = false;
                    if (req.note() == null || req.note().isBlank()) {
                        throw new BizException(item.getName() + " 检验不合格/超限（" + ipcLimitText(item) + "），请在备注里写明现场情况");
                    }
                    Deviation dev = deviationService.createForOrder(mo, s.getName() + "：" + item.getName() + " 异常",
                            "实测/判定：" + measuredDesc + "，标准：" + ipcLimitText(item) + "。现场情况：" + req.note().trim());
                    item.setDeviationId(dev.getId());
                    if (s.getDeviationId() == null) {
                        s.setDeviationId(dev.getId());
                    }
                    detail.append("，偏差 ").append(dev.getDeviationNo());
                }
                stepIpcs.save(item);
            }
            s.setIpcPass(allPass);
        } else if (s.getIpcName() != null) {
            if (req.ipcValue() == null) {
                throw new BizException("请填写过程检验“" + s.getIpcName() + "”的实测值");
            }
            boolean pass = (s.getIpcMin() == null || req.ipcValue().compareTo(s.getIpcMin()) >= 0)
                    && (s.getIpcMax() == null || req.ipcValue().compareTo(s.getIpcMax()) <= 0);
            s.setIpcValue(req.ipcValue());
            s.setIpcPass(pass);
            detail.append("，").append(s.getIpcName()).append(" ").append(plain(req.ipcValue()))
                    .append(s.getIpcUnit() == null ? "" : " " + s.getIpcUnit()).append(pass ? "" : "（超限）");
            if (!pass) {
                if (req.note() == null || req.note().isBlank()) {
                    throw new BizException(s.getIpcName() + " 超出限度（" + limits(s) + "），请在备注里写明现场情况");
                }
                Deviation deviation = deviationService.createForOrder(mo, s.getName() + "：" + s.getIpcName() + " 超限",
                        "实测 " + plain(req.ipcValue()) + (s.getIpcUnit() == null ? "" : " " + s.getIpcUnit())
                                + "，限度 " + limits(s) + "。现场情况：" + req.note().trim());
                s.setDeviationId(deviation.getId());
                detail.append("，偏差 ").append(deviation.getDeviationNo());
            }
        }
        if (!boundEqIds.isEmpty()) {
            s.setEquipmentId(boundEqIds.get(0));
            for (Long eqId : boundEqIds) {
                BatchRecordStepEquipment se = new BatchRecordStepEquipment();
                se.setStepId(s.getId());
                se.setEquipmentId(eqId);
                stepEquipments.save(se);
            }
        }
        s.setNote(blankToNull(req.note()));
        s.setOperator(operator);
        s.setDoneAt(now);
        s.setStatus(StepStatus.DONE);
        steps.save(s);
        List<String> problems = materialProblems(moId);
        audit.log("批记录执行工序", mo.getMoNo(), "第 " + stepNo + " 道：" + detail
                + (problems.isEmpty() ? "" : "。物料提醒：" + String.join("；", problems))
                + (healthWarn == null ? "" : "。" + healthWarn), s.getNote());
        return toView(mo);
    }

    /** 关键工序复核：复核人不能是操作人。 */
    @Transactional
    @LocksFirst
    public RecordView review(Long moId, int stepNo, AppUser signer) {
        MfgOrder mo = requireRunning(moId);
        BatchRecordStep s = steps.findByMoIdAndStepNo(moId, stepNo).orElseThrow(() -> BizException.notFound("工序"));
        if (!s.isCritical()) {
            throw new BizException("第 " + stepNo + " 道工序不是关键工序，不需要复核");
        }
        if (s.getStatus() != StepStatus.DONE) {
            throw new BizException("第 " + stepNo + " 道工序当前为" + s.getStatus().getLabel() + "，不能复核");
        }
        if (signer.getUsername().equals(s.getOperator())) {
            throw new BizException("复核要由操作人以外的人进行");
        }
        s.setReviewer(signer.getDisplayName());
        s.setReviewedAt(time.now());
        s.setStatus(StepStatus.REVIEWED);
        steps.save(s);
        audit.log("批记录复核工序", mo.getMoNo(), "第 " + stepNo + " 道：" + s.getName() + "，复核人 " + signer.getDisplayName());
        return toView(mo);
    }

    // ---------- 批记录受控更正（划改留痕 + 质量签批） ----------

    @Transactional
    @LocksFirst
    public RecordView requestCorrection(Long moId, int stepNo, CorrectionReq req) {
        MfgOrder mo = lockMo(moId);
        if (mo.getStatus() == MoStatus.CANCELLED || mo.getStatus() == MoStatus.SCRAPPED || mo.getStatus() == MoStatus.PLANNED) {
            throw new BizException(mo.getMoNo() + " 当前为" + mo.getStatus().getLabel() + "，不能申请批记录更正");
        }
        if (mo.getOutBatchId() != null) {
            Batch out = batches.findById(mo.getOutBatchId()).orElse(null);
            if (out != null && out.getStatus() == BatchStatus.RELEASED) {
                throw new BizException("成品批次 " + out.getBatchNo() + " 已上市放行，批记录已锁定，不能再更正");
            }
        }
        BatchRecordStep s = steps.findByMoIdAndStepNo(moId, stepNo).orElseThrow(() -> BizException.notFound("工序"));
        if (s.getStatus() == StepStatus.PENDING) {
            throw new BizException("第 " + stepNo + " 道工序尚未执行，直接填报即可");
        }
        String field = req.fieldName().trim().toUpperCase();
        BatchRecordStepCorrection c = new BatchRecordStepCorrection();
        c.setMoId(moId);
        c.setStepId(s.getId());
        c.setStepNo(stepNo);
        c.setFieldName(field);
        switch (field) {
            case "NOTE" -> {
                c.setFieldLabel("工序备注");
                c.setOldValue(s.getNote() == null ? "（空）" : s.getNote());
                c.setNewValue(blankToNull(req.newValue()) == null ? "（空）" : req.newValue().trim());
            }
            case "IPC_VALUE" -> {
                if (s.getIpcName() == null) {
                    throw new BizException("该工序没有单参数过程检验项");
                }
                if (req.newIpcValue() == null) {
                    throw new BizException("请填写更正后的实测值");
                }
                c.setFieldLabel("过程检验：" + s.getIpcName());
                c.setOldValue(s.getIpcValue() == null ? "（空）" : plain(s.getIpcValue()));
                c.setNewValue(plain(req.newIpcValue()));
                c.setNewIpcValue(req.newIpcValue());
            }
            case "IPC_ITEM" -> {
                if (req.ipcItemId() == null) {
                    throw new BizException("请选择要更正的过程检验子项");
                }
                BatchRecordStepIpc item = stepIpcs.findById(req.ipcItemId())
                        .filter(x -> x.getStepId().equals(s.getId()))
                        .orElseThrow(() -> BizException.notFound("过程检验项"));
                c.setIpcItemId(item.getId());
                c.setFieldLabel("过程检验：" + item.getName());
                if ("QUALITATIVE".equals(item.getValueType())) {
                    if (req.newIpcPass() == null) {
                        throw new BizException("请选择更正后的定性判定（合格/不合格）");
                    }
                    c.setOldValue((Boolean.TRUE.equals(item.getIpcPass()) ? "合格" : "不合格")
                            + (item.getTextValue() == null ? "" : "（" + item.getTextValue() + "）"));
                    String nt = blankToNull(req.newValue());
                    c.setNewValue((req.newIpcPass() ? "合格" : "不合格") + (nt == null ? "" : "（" + nt + "）"));
                    c.setNewIpcPass(req.newIpcPass());
                } else {
                    if (req.newIpcValue() == null) {
                        throw new BizException("请填写更正后的实测值");
                    }
                    c.setOldValue(item.getIpcValue() == null ? "（空）" : plain(item.getIpcValue()));
                    c.setNewValue(plain(req.newIpcValue()));
                    c.setNewIpcValue(req.newIpcValue());
                }
            }
            default -> throw new BizException("不支持更正字段：" + field + "（支持 IPC_VALUE / IPC_ITEM / NOTE）");
        }
        c.setReason(req.reason().trim());
        c.setStatus("PENDING");
        c.setRequestedBy(currentUser.usernameOrSystem());
        c.setRequestedAt(time.now());
        corrections.save(c);
        audit.log("申请批记录更正", mo.getMoNo(), "第 " + stepNo + " 道 " + c.getFieldLabel() + "：" + c.getOldValue() + " → " + c.getNewValue(), c.getReason());
        return toView(mo);
    }

    @Transactional
    @LocksFirst
    public RecordView decideCorrection(Long moId, Long correctionId, CorrectionDecideReq req, AppUser signer) {
        MfgOrder mo = lockMo(moId);
        BatchRecordStepCorrection c = corrections.findById(correctionId)
                .filter(x -> x.getMoId().equals(moId))
                .orElseThrow(() -> BizException.notFound("批记录更正申请"));
        if (!"PENDING".equals(c.getStatus())) {
            throw new BizException("该更正申请已处理");
        }
        if (signer.getUsername().equals(c.getRequestedBy())) {
            throw new BizException("批记录更正必须由申请人以外的质量人员签批");
        }
        String note = blankToNull(req.note());
        if (!req.approve() && note == null) {
            throw new BizException("驳回时请填写原因");
        }
        if (req.approve()) {
            BatchRecordStep s = steps.findById(c.getStepId()).orElseThrow(() -> BizException.notFound("工序"));
            switch (c.getFieldName()) {
                case "NOTE" -> s.setNote("（空）".equals(c.getNewValue()) ? null : c.getNewValue());
                case "IPC_VALUE" -> {
                    BigDecimal val = c.getNewIpcValue();
                    boolean pass = (s.getIpcMin() == null || val.compareTo(s.getIpcMin()) >= 0)
                            && (s.getIpcMax() == null || val.compareTo(s.getIpcMax()) <= 0);
                    s.setIpcValue(val);
                    s.setIpcPass(pass);
                    if (!pass && s.getDeviationId() == null) {
                        Deviation d = deviationService.createForOrder(mo, s.getName() + "：" + s.getIpcName() + " 更正后超限",
                                "批记录更正后实测 " + plain(val) + "，限度 " + limits(s) + "。更正原因：" + c.getReason());
                        s.setDeviationId(d.getId());
                    }
                }
                case "IPC_ITEM" -> {
                    BatchRecordStepIpc item = stepIpcs.findById(c.getIpcItemId()).orElseThrow(() -> BizException.notFound("过程检验项"));
                    boolean pass;
                    if ("QUALITATIVE".equals(item.getValueType())) {
                        pass = Boolean.TRUE.equals(c.getNewIpcPass());
                        item.setIpcPass(pass);
                        String nv = c.getNewValue();
                        int idx = nv == null ? -1 : nv.indexOf('（');
                        item.setTextValue(idx >= 0 && nv.endsWith("）") ? nv.substring(idx + 1, nv.length() - 1) : null);
                    } else {
                        BigDecimal val = c.getNewIpcValue();
                        pass = (item.getIpcMin() == null || val.compareTo(item.getIpcMin()) >= 0)
                                && (item.getIpcMax() == null || val.compareTo(item.getIpcMax()) <= 0);
                        item.setIpcValue(val);
                        item.setIpcPass(pass);
                    }
                    if (!pass && item.getDeviationId() == null) {
                        Deviation d = deviationService.createForOrder(mo, s.getName() + "：" + item.getName() + " 更正后异常",
                                "批记录更正后结果：" + c.getNewValue() + "，标准：" + ipcLimitText(item) + "。更正原因：" + c.getReason());
                        item.setDeviationId(d.getId());
                        if (s.getDeviationId() == null) s.setDeviationId(d.getId());
                    }
                    stepIpcs.save(item);
                    boolean allPass = stepIpcs.findByStepIdOrderBySeqNoAsc(s.getId()).stream().allMatch(x -> !Boolean.FALSE.equals(x.getIpcPass()));
                    s.setIpcPass(allPass);
                }
                default -> { }
            }
            steps.save(s);
            c.setStatus("APPROVED");
        } else {
            c.setStatus("REJECTED");
        }
        c.setDecidedBy(signer.getUsername());
        c.setDecidedAt(time.now());
        c.setDecideNote(note);
        corrections.save(c);
        audit.log(req.approve() ? "批准批记录更正" : "驳回批记录更正", mo.getMoNo(),
                "第 " + c.getStepNo() + " 道 " + c.getFieldLabel() + "：" + c.getOldValue() + " → " + c.getNewValue()
                        + "，签批人 " + signer.getDisplayName(), note);
        return toView(mo);
    }

    // ---------- 车间称量配料双人复核 ----------

    @Transactional
    @LocksFirst
    public RecordView addWeighing(Long moId, WeighingReq req) {
        MfgOrder mo = requireRunning(moId);
        requireRecord(mo);
        requireNotCleared(mo, "登记称量复核");
        Map<Long, BigDecimal> net = new LinkedHashMap<>();
        issues.findByMoIdOrderByIdAsc(moId).forEach(i -> net.merge(i.getBatchId(), i.getQty(), BigDecimal::add));
        BigDecimal issuedQty = net.get(req.batchId());
        if (issuedQty == null || issuedQty.signum() <= 0) {
            throw new BizException("所选批次未发给本工单或已全部退库，不能登记称量");
        }
        Batch b = batches.findById(req.batchId()).orElseThrow(() -> BizException.notFound("批次"));
        Item item = lookup.item(b.getItemId());
        BatchWeighingCheck w = new BatchWeighingCheck();
        w.setMoId(moId);
        w.setItemId(item.getId());
        w.setBatchId(b.getId());
        w.setTheoreticalQty(req.theoreticalQty());
        w.setActualQty(req.actualQty());
        w.setUnit(item.getUnit());
        w.setWeighedBy(currentUser.usernameOrSystem());
        w.setWeighedAt(time.now());
        w.setNote(blankToNull(req.note()));
        weighings.save(w);
        audit.log("车间称量登记", mo.getMoNo(), item.getName() + " 批号 " + b.getBatchNo()
                + "，理论 " + plain(req.theoreticalQty()) + " / 实称 " + plain(req.actualQty()) + " " + item.getUnit(), w.getNote());
        return toView(mo);
    }

    @Transactional
    @LocksFirst
    public RecordView verifyWeighing(Long moId, Long checkId, AppUser signer) {
        MfgOrder mo = requireRunning(moId);
        BatchWeighingCheck w = weighings.findById(checkId)
                .filter(x -> x.getMoId().equals(moId))
                .orElseThrow(() -> BizException.notFound("称量记录"));
        if (w.getVerifiedAt() != null) {
            throw new BizException("该条称量记录已复核");
        }
        if (signer.getUsername().equals(w.getWeighedBy())) {
            throw new BizException("称量复核人不能是称量人，请由另一位人员复核");
        }
        w.setVerifiedBy(signer.getUsername());
        w.setVerifiedAt(time.now());
        weighings.save(w);
        audit.log("车间称量复核", mo.getMoNo(), lookup.item(w.getItemId()).getName() + "，复核人 " + signer.getDisplayName());
        return toView(mo);
    }

    // ---------- 车间执行工作台 ----------

    @Transactional(readOnly = true)
    public WorkbenchView workbench() {
        List<WorkAreaService.AreaView> areaList = workAreaService.list();
        List<MfgOrder> running = orders.findByMoTypeAndStatusIn(MoType.OWN, List.of(MoStatus.ISSUED));
        if (running.isEmpty()) {
            int scrapPending = clearances.findScrappedUncleared().size();
            return new WorkbenchView(areaList, List.of(), 0, 0, scrapPending);
        }
        List<Long> moIds = running.stream().map(MfgOrder::getId).toList();
        Map<Long, List<BatchRecordStep>> stepsByMo = steps.findByMoIdInOrderByMoIdAscStepNoAsc(moIds).stream()
                .collect(Collectors.groupingBy(BatchRecordStep::getMoId));
        Map<Long, List<LineClearance>> clByMo = clearances.findByMoIdInAndVoidedAtIsNull(moIds).stream()
                .collect(Collectors.groupingBy(LineClearance::getMoId));
        Map<Long, Long> pendingCorrByMo = corrections.findByStatusOrderByIdAsc("PENDING").stream()
                .collect(Collectors.groupingBy(BatchRecordStepCorrection::getMoId, Collectors.counting()));
        LocalDate today = time.today();
        List<WorkbenchOrder> rows = new ArrayList<>();
        int reviewTotal = 0;
        int corrTotal = 0;
        for (MfgOrder mo : running) {
            Item fg = lookup.item(mo.getFgItemId());
            List<BatchRecordStep> ms = stepsByMo.getOrDefault(mo.getId(), List.of());
            List<LineClearance> mcs = clByMo.getOrDefault(mo.getId(), List.of());
            LineClearance before = mcs.stream().filter(c -> c.getPhase() == ClearancePhase.BEFORE).findFirst().orElse(null);
            boolean afterCleared = mcs.stream().anyMatch(c -> c.getPhase() == ClearancePhase.AFTER);
            int done = (int) ms.stream().filter(s -> s.getStatus() != StepStatus.PENDING).count();
            int pendingReview = (int) ms.stream().filter(s -> s.isCritical() && s.getStatus() == StepStatus.DONE).count();
            int pendingCorr = pendingCorrByMo.getOrDefault(mo.getId(), 0L).intValue();
            int matProbs = com.cosmetic.scm.security.FormulaAccess.hidden() ? 0 : materialProblems(mo.getId()).size();
            reviewTotal += pendingReview;
            corrTotal += pendingCorr;
            String nextAction;
            if (before == null) nextAction = "待开工前清场";
            else if (pendingReview > 0) nextAction = "待关键工序复核（" + pendingReview + "）";
            else if (done < ms.size()) nextAction = "执行第 " + (done + 1) + "/" + ms.size() + " 道工序";
            else if (pendingCorr > 0) nextAction = "待批记录更正签批";
            else if (!afterCleared) nextAction = "待完工后清场";
            else nextAction = "可完工入库";
            boolean overdue = mo.getPlannedDate() != null && mo.getPlannedDate().isBefore(today);
            rows.add(new WorkbenchOrder(mo.getId(), mo.getMoNo(), fg.getCode(), fg.getName(), mo.getPlannedQty(), fg.getUnit(),
                    mo.getPlannedDate(), overdue, before == null ? null : before.getArea(), before != null, afterCleared,
                    ms.size(), done, pendingReview, pendingCorr, matProbs, nextAction));
        }
        rows.sort(Comparator.comparing(WorkbenchOrder::overdue).reversed().thenComparing(WorkbenchOrder::moId));
        return new WorkbenchView(areaList, rows, reviewTotal, corrTotal, clearances.findScrappedUncleared().size());
    }

    // ---------- 内部 ----------

    private void checkOrder(List<BatchRecordStep> list, int stepNo) {
        for (BatchRecordStep prev : list) {
            if (prev.getStepNo() < stepNo) {
                if (prev.getStatus() == StepStatus.PENDING) {
                    throw new BizException("请按顺序执行：第 " + prev.getStepNo() + " 道工序“" + prev.getName() + "”还没做");
                }
                if (prev.isCritical() && prev.getStatus() != StepStatus.REVIEWED) {
                    throw new BizException("关键工序“" + prev.getName() + "”还没复核，复核后才能继续");
                }
            }
        }
    }

    private List<Long> resolveEquipmentIds(StepReq req) {
        Set<Long> set = new LinkedHashSet<>();
        if (req.equipmentIds() != null) {
            req.equipmentIds().stream().filter(Objects::nonNull).forEach(set::add);
        }
        if (set.isEmpty() && req.equipmentId() != null) {
            set.add(req.equipmentId());
        }
        return set.stream().sorted().toList();
    }

    /** 检查操作人健康证明有效性；开启 MES_REQUIRE_HEALTH_CERT 策略时拦截，否则返回提醒文本写入审计。 */
    private String checkOperatorHealth(String username) {
        StaffMember staff = staffMembers.findFirstByUsername(username).orElse(null);
        if (staff == null || !staff.isDirectProduction()) {
            return null;
        }
        List<StaffChecks.Row> rows = StaffChecks.rows(healthChecks, trainingAttendees, List.of(staff), time.today());
        if (rows.isEmpty() || !rows.get(0).health().problem()) {
            return null;
        }
        String msg = "从业人员健康检查状态异常（" + rows.get(0).health().getLabel() + "）";
        if (qmsPolicies.enabled("MES_REQUIRE_HEALTH_CERT")) {
            throw new BizException("操作人员当前无有效健康检查证明（" + rows.get(0).health().getLabel() + "），按质量管控策略不能执行直接生产操作");
        }
        return "健康证提醒：" + msg;
    }

    /** 汇总本工单涉及的操作人中，健康检查状态异常的提示（遵守健康信息隐私规则）。 */
    private List<String> buildHealthWarnings(List<BatchRecordStep> list) {
        Set<String> usernames = list.stream().map(BatchRecordStep::getOperator).filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (usernames.isEmpty()) {
            return List.of();
        }
        List<StaffMember> linked = usernames.stream()
                .map(u -> staffMembers.findFirstByUsername(u).orElse(null))
                .filter(s -> s != null && s.isDirectProduction())
                .toList();
        if (linked.isEmpty()) {
            return List.of();
        }
        List<StaffChecks.Row> bad = StaffChecks.rows(healthChecks, trainingAttendees, linked, time.today()).stream()
                .filter(r -> r.health().problem()).toList();
        if (bad.isEmpty()) {
            return List.of();
        }
        if (Capability.VIEW_STAFF_FILE.granted()) {
            return bad.stream().map(r -> r.staff().getName() + "（" + r.staff().getStaffNo() + "）健康检查" + r.health().getLabel()).toList();
        }
        return List.of("本批操作人员中有 " + bad.size() + " 人健康检查状态异常，请质量部门核查从业人员健康档案");
    }

    /** 如果开工前清场区域关联了环境监测区（storage_area），查询生产期间温湿度记录快照。 */
    private EnvSnapshot buildEnvSnapshot(List<LineClearance> activeClearances, StepDates stepDates) {
        LineClearance before = activeClearances.stream().filter(c -> c.getPhase() == ClearancePhase.BEFORE).findFirst().orElse(null);
        if (before == null || before.getAreaId() == null) {
            return null;
        }
        WorkArea area = areas.findById(before.getAreaId()).orElse(null);
        if (area == null || area.getStorageAreaId() == null) {
            return null;
        }
        StorageArea sa = storageAreas.findById(area.getStorageAreaId()).orElse(null);
        if (sa == null) {
            return null;
        }
        LineClearance after = activeClearances.stream().filter(c -> c.getPhase() == ClearancePhase.AFTER).findFirst().orElse(null);
        LocalDate from = before.getSignedAt() != null ? before.getSignedAt().toLocalDate() : stepDates.first();
        if (stepDates.first() != null && (from == null || stepDates.first().isBefore(from))) {
            from = stepDates.first();
        }
        LocalDate to = after != null && after.getSignedAt() != null ? after.getSignedAt().toLocalDate()
                : (stepDates.last() != null ? stepDates.last() : time.today());
        if (from == null) from = time.today();
        if (to.isBefore(from)) to = from;
        List<EnvRecord> recs = envRecords.findTop1000ByAreaIdAndRecordedOnBetweenOrderByRecordedAtDescIdDesc(sa.getId(), from, to)
                .stream().filter(r -> !r.isVoided()).toList();
        List<EnvExcursion> excs = envExcursions.findByVoidedFalseAndStartedAtLessThanAndLastAtGreaterThanEqual(
                        to.plusDays(1).atStartOfDay(), from.atStartOfDay())
                .stream().filter(e -> sa.getId().equals(e.getAreaId())).toList();
        BigDecimal minT = recs.stream().map(EnvRecord::getTemp).filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null);
        BigDecimal maxT = recs.stream().map(EnvRecord::getTemp).filter(Objects::nonNull).max(BigDecimal::compareTo).orElse(null);
        BigDecimal minRh = recs.stream().map(EnvRecord::getRh).filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null);
        BigDecimal maxRh = recs.stream().map(EnvRecord::getRh).filter(Objects::nonNull).max(BigDecimal::compareTo).orElse(null);
        List<EnvSample> recent = recs.stream().limit(20)
                .map(r -> new EnvSample(r.getRecordedAt(), r.getTemp(), r.getRh(), r.isInRange(), r.getDevice())).toList();
        return new EnvSnapshot(sa.getId(), sa.getCode() + " " + sa.getName(), from, to, recs.size(), excs.size(),
                minT, maxT, minRh, maxRh, recent);
    }

    /** 这个区域上一张单做的产品和批号，系统里没有记录的为空。 */
    private java.util.Optional<String> previousProduct(WorkArea area) {
        return clearances.findFirstByAreaIdAndPhaseAndVoidedAtIsNullOrderByIdDesc(area.getId(), ClearancePhase.BEFORE)
                .flatMap(c -> orders.findById(c.getMoId()))
                .map(m -> {
                    String no = m.getOutBatchId() == null ? m.getMoNo() : batches.findById(m.getOutBatchId()).map(Batch::getBatchNo).orElse(m.getMoNo());
                    String name = lookup.item(m.getFgItemId()).getName();
                    int room = 100 - no.length() - 1;
                    return (name.length() > room ? name.substring(0, room) : name) + " " + no;
                });
    }

    private MfgOrder requireMo(Long moId) {
        return orders.findById(moId).orElseThrow(() -> BizException.notFound("生产单"));
    }

    private MfgOrder requireRunning(Long moId) {
        MfgOrder mo = lockMo(moId);
        requireIssued(mo);
        return mo;
    }

    private MfgOrder lockMo(Long moId) {
        return orders.lockById(moId).orElseThrow(() -> BizException.notFound("生产单"));
    }

    private static void requireIssued(MfgOrder mo) {
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前为" + mo.getStatus().getLabel() + "，批记录只能在已发料、未入库时填写");
        }
    }

    private void requireNotStopped(MfgOrder mo, String action) {
        com.cosmetic.scm.recall.RecallStops.requireNone(recalls, items, lookup.item(mo.getFgItemId()), action);
    }

    /** 发给这张单、还没退回的料里，现在不是放行状态的批次。 */
    @Transactional(readOnly = true)
    public List<String> materialProblems(Long moId) {
        Map<Long, BigDecimal> net = new LinkedHashMap<>();
        issues.findByMoIdOrderByIdAsc(moId).forEach(i -> net.merge(i.getBatchId(), i.getQty(), BigDecimal::add));
        return batches.findAllById(net.entrySet().stream().filter(e -> e.getValue().signum() > 0).map(Map.Entry::getKey).toList()).stream()
                .filter(b -> b.getStatus() == BatchStatus.FROZEN || b.getStatus() == BatchStatus.REJECTED)
                .map(b -> lookup.item(b.getItemId()).getName() + " " + b.getBatchNo() + " " + b.getStatus().getLabel()).toList();
    }

    private static StepDates dates(List<BatchRecordStep> list) {
        List<LocalDate> days = list.stream().map(BatchRecordStep::getDoneAt).filter(Objects::nonNull).map(LocalDateTime::toLocalDate).sorted().toList();
        return days.isEmpty() ? new StepDates(null, null) : new StepDates(days.get(0), days.get(days.size() - 1));
    }

    private List<BatchRecordStep> requireRecord(MfgOrder mo) {
        List<BatchRecordStep> list = steps.findByMoIdOrderByStepNo(mo.getId());
        if (list.isEmpty()) {
            throw new BizException(mo.getMoNo() + " 没有批生产记录（委托生产，或者还没有发料）");
        }
        return list;
    }

    private RecordView toView(MfgOrder mo) {
        List<BatchRecordStep> list = steps.findByMoIdOrderByStepNo(mo.getId());
        List<Long> stepIds = list.stream().map(BatchRecordStep::getId).toList();
        // 批量加载子数据，消除 N+1
        Map<Long, List<BatchRecordStepIpc>> ipcsByStep = stepIds.isEmpty() ? Map.of()
                : stepIpcs.findByStepIdInOrderBySeqNoAsc(stepIds).stream().collect(Collectors.groupingBy(BatchRecordStepIpc::getStepId));
        Map<Long, List<BatchRecordStepEquipment>> eqsByStep = stepIds.isEmpty() ? Map.of()
                : stepEquipments.findByStepIdInOrderByIdAsc(stepIds).stream().collect(Collectors.groupingBy(BatchRecordStepEquipment::getStepId));

        Set<Long> devIds = new LinkedHashSet<>();
        list.stream().map(BatchRecordStep::getDeviationId).filter(Objects::nonNull).forEach(devIds::add);
        ipcsByStep.values().stream().flatMap(Collection::stream).map(BatchRecordStepIpc::getDeviationId).filter(Objects::nonNull).forEach(devIds::add);
        Map<Long, String> devNos = devIds.isEmpty() ? Map.of()
                : deviations.findAllById(devIds).stream().collect(Collectors.toMap(Deviation::getId, Deviation::getDeviationNo));

        Set<Long> eqIds = new LinkedHashSet<>();
        list.stream().map(BatchRecordStep::getEquipmentId).filter(Objects::nonNull).forEach(eqIds::add);
        eqsByStep.values().stream().flatMap(Collection::stream).map(BatchRecordStepEquipment::getEquipmentId).forEach(eqIds::add);
        Map<Long, String> eqNames = eqIds.isEmpty() ? Map.of()
                : equipment.findAllById(eqIds).stream().collect(Collectors.toMap(Equipment::getId, e -> e.getCode() + " " + e.getName()));

        List<LineClearance> rawClearances = clearances.findByMoIdOrderById(mo.getId());
        List<BatchRecordStepCorrection> rawCorrections = corrections.findByMoIdOrderByIdDesc(mo.getId());
        List<BatchWeighingCheck> rawWeighings = com.cosmetic.scm.security.FormulaAccess.hidden() ? List.of() : weighings.findByMoIdOrderByIdAsc(mo.getId());

        // 批量解析用户显示名
        Set<String> usernames = new LinkedHashSet<>();
        list.stream().map(BatchRecordStep::getOperator).filter(Objects::nonNull).forEach(usernames::add);
        rawClearances.stream().map(LineClearance::getVoidedBy).filter(Objects::nonNull).forEach(usernames::add);
        rawCorrections.forEach(c -> {
            if (c.getRequestedBy() != null) usernames.add(c.getRequestedBy());
            if (c.getDecidedBy() != null) usernames.add(c.getDecidedBy());
        });
        rawWeighings.forEach(w -> {
            if (w.getWeighedBy() != null) usernames.add(w.getWeighedBy());
            if (w.getVerifiedBy() != null) usernames.add(w.getVerifiedBy());
        });
        Map<String, String> userNames = new HashMap<>();
        for (String u : usernames) {
            users.findByUsername(u).ifPresent(appUser -> userNames.put(u, appUser.getDisplayName()));
        }

        // 统计每道工序的附件数
        Map<Long, Long> attCounts = new HashMap<>();
        for (Long sid : stepIds) {
            long cnt = attachments.findByOwnerTypeAndOwnerIdOrderByIdDesc(OwnerType.BATCH_RECORD_STEP, sid).size();
            if (cnt > 0) attCounts.put(sid, cnt);
        }

        List<StepView> stepViews = list.stream().map(s -> {
            List<String> boundEqNames = new ArrayList<>();
            List<BatchRecordStepEquipment> multi = eqsByStep.getOrDefault(s.getId(), List.of());
            if (!multi.isEmpty()) {
                for (BatchRecordStepEquipment se : multi) {
                    String n = eqNames.get(se.getEquipmentId());
                    if (n != null) boundEqNames.add(n);
                }
            } else if (s.getEquipmentId() != null) {
                String n = eqNames.get(s.getEquipmentId());
                if (n != null) boundEqNames.add(n);
            }
            List<StepIpcView> ivs = ipcsByStep.getOrDefault(s.getId(), List.of()).stream()
                    .map(i -> new StepIpcView(i.getId(), i.getSeqNo(), i.getName(), i.getValueType(), i.getIpcMin(), i.getIpcMax(),
                            i.getIpcUnit(), i.getExpectedText(), i.getIpcValue(), i.getTextValue(), i.getIpcPass(),
                            i.getDeviationId(), i.getDeviationId() == null ? null : devNos.get(i.getDeviationId())))
                    .toList();
            return new StepView(s.getId(), s.getStepNo(), s.getName(), s.getInstruction(), s.isCritical(),
                    s.getIpcName(), s.getIpcMin(), s.getIpcMax(), s.getIpcUnit(), s.getStatus(), s.getStatus().getLabel(),
                    s.getIpcValue(), s.getIpcPass(), s.getNote(), s.getOperator(),
                    s.getOperator() == null ? null : userNames.getOrDefault(s.getOperator(), s.getOperator()),
                    s.getStartedAt(), s.getDoneAt(), s.getReviewer(), s.getReviewedAt(), s.getDeviationId(),
                    s.getDeviationId() == null ? null : devNos.get(s.getDeviationId()),
                    s.isRequiresEquipment(), boundEqNames.isEmpty() ? null : String.join("、", boundEqNames),
                    boundEqNames, ivs, attCounts.getOrDefault(s.getId(), 0L));
        }).toList();

        List<ClearanceView> allClearances = rawClearances.stream()
                .map(c -> new ClearanceView(c.getId(), c.getPhase(), c.getPhase().getLabel(), c.getAreaId(), c.getArea(),
                        c.getPrevProduct(), c.getNote(), c.isMaterialsCleared(), c.isEquipmentCleaned(), c.isDocumentsCleared(),
                        c.getSignedBy(), c.getSignedAt(), c.getVoidedBy(),
                        c.getVoidedBy() == null ? null : userNames.getOrDefault(c.getVoidedBy(), c.getVoidedBy()),
                        c.getVoidedAt(), c.getVoidReason()))
                .toList();
        List<LineClearance> activeRawClearances = rawClearances.stream().filter(c -> c.getVoidedAt() == null).toList();

        List<CorrectionView> corrViews = rawCorrections.stream()
                .map(c -> new CorrectionView(c.getId(), c.getStepId(), c.getStepNo(), c.getFieldName(), c.getFieldLabel(),
                        c.getOldValue(), c.getNewValue(), c.getReason(), c.getStatus(), correctionStatusLabel(c.getStatus()),
                        c.getRequestedBy(), userNames.getOrDefault(c.getRequestedBy(), c.getRequestedBy()), c.getRequestedAt(),
                        c.getDecidedBy(), c.getDecidedBy() == null ? null : userNames.getOrDefault(c.getDecidedBy(), c.getDecidedBy()),
                        c.getDecidedAt(), c.getDecideNote()))
                .toList();

        Map<Long, Batch> batchMap = rawWeighings.isEmpty() ? Map.of()
                : batches.findAllById(rawWeighings.stream().map(BatchWeighingCheck::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, b -> b));
        List<WeighingView> weighViews = rawWeighings.stream().map(w -> {
            Item it = lookup.item(w.getItemId());
            Batch b = batchMap.get(w.getBatchId());
            return new WeighingView(w.getId(), w.getItemId(), it.getCode(), it.getName(), w.getBatchId(),
                    b == null ? "#" + w.getBatchId() : b.getBatchNo(), w.getTheoreticalQty(), w.getActualQty(), w.getUnit(),
                    w.getWeighedBy(), userNames.getOrDefault(w.getWeighedBy(), w.getWeighedBy()), w.getWeighedAt(),
                    w.getVerifiedBy(), w.getVerifiedBy() == null ? null : userNames.getOrDefault(w.getVerifiedBy(), w.getVerifiedBy()),
                    w.getVerifiedAt(), w.getNote());
        }).toList();

        StepDates d = dates(list);
        Integer version = mo.getRoutingVersionId() == null ? null : routingVersions.findById(mo.getRoutingVersionId()).map(RoutingVersion::getVersionNo).orElse(null);
        return new RecordView(mo.getId(), mo.getMoNo(), mo.getStatus(), !list.isEmpty(), version, stepViews,
                allClearances.stream().filter(c -> c.voidedAt() == null).toList(),
                allClearances.stream().filter(c -> c.voidedAt() != null).toList(),
                missing(mo.getId()),
                list.isEmpty() || com.cosmetic.scm.security.FormulaAccess.hidden() ? List.of() : materialProblems(mo.getId()),
                d.first(), d.last(), corrViews, weighViews, buildEnvSnapshot(activeRawClearances, d), buildHealthWarnings(list));
    }

    private static String correctionStatusLabel(String status) {
        return switch (status) {
            case "PENDING" -> "待签批";
            case "APPROVED" -> "已批准";
            case "REJECTED" -> "已驳回";
            default -> status;
        };
    }

    private static String ipcLimitText(BatchRecordStepIpc i) {
        if ("QUALITATIVE".equals(i.getValueType())) {
            return i.getExpectedText() == null ? "合格" : i.getExpectedText();
        }
        String unit = i.getIpcUnit() == null ? "" : " " + i.getIpcUnit();
        if (i.getIpcMin() != null && i.getIpcMax() != null) {
            return plain(i.getIpcMin()) + "–" + plain(i.getIpcMax()) + unit;
        }
        return i.getIpcMin() != null ? "不低于 " + plain(i.getIpcMin()) + unit : "不高于 " + plain(i.getIpcMax()) + unit;
    }

    private static String limits(BatchRecordStep s) {
        String unit = s.getIpcUnit() == null ? "" : " " + s.getIpcUnit();
        if (s.getIpcMin() != null && s.getIpcMax() != null) {
            return plain(s.getIpcMin()) + "–" + plain(s.getIpcMax()) + unit;
        }
        return s.getIpcMin() != null ? "不低于 " + plain(s.getIpcMin()) + unit : "不高于 " + plain(s.getIpcMax()) + unit;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
