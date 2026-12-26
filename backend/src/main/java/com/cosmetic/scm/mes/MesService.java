package com.cosmetic.scm.mes;

import com.cosmetic.scm.common.Qty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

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
import com.cosmetic.scm.domain.StepStatus;
import com.cosmetic.scm.domain.rules.BatchRecordRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 自产的电子批生产记录。发料时把工艺路线固化到工单上（之后改路线不影响这张单），然后：
 * 开工前清场 → 按顺序执行工序、填过程检验 → 关键工序他人复核 → 完工后清场 → 才能完工入库。
 * 过程检验超限不阻止继续生产，但自动生成重大偏差：偏差没关闭，这批不能上市放行。
 * 没有生效工艺路线的成品不能发料；委托生产的批记录在受托厂，不走这里。工艺路线的签批在 {@link RoutingService}。
 */
@Service
@RequiredArgsConstructor
public class MesService {

    private final RoutingStepRepository routing;
    private final BatchRecordStepRepository steps;
    private final LineClearanceRepository clearances;
    private final MfgOrderRepository orders;
    private final DeviationService deviationService;
    private final DeviationRepository deviations;
    private final EquipmentRepository equipment;
    private final EquipmentService equipmentService;
    private final RoutingVersionRepository routingVersions;
    private final WorkAreaRepository areas;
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

    public record StepReq(@Qty BigDecimal ipcValue, @Size(max = 500) String note, Long equipmentId) {

        public StepReq(BigDecimal ipcValue, String note) {
            this(ipcValue, note, null);
        }
    }

    public record ReviewReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 300) String reason, @NotBlank(message = "请输入签批密码") String password) {
    }

    public record StepView(int stepNo, String name, String instruction, boolean critical, String ipcName, BigDecimal ipcMin,
                           BigDecimal ipcMax, String ipcUnit, StepStatus status, String statusLabel, BigDecimal ipcValue,
                           Boolean ipcPass, String note, String operator, LocalDateTime doneAt, String reviewer,
                           LocalDateTime reviewedAt, Long deviationId, String deviationNo, boolean requiresEquipment, String equipmentName) {
    }

    /** voidReason 不为空的是作废过的。 */
    public record ClearanceView(Long id, ClearancePhase phase, String phaseLabel, Long areaId, String area, String prevProduct, String note,
                                String signedBy, LocalDateTime signedAt, String voidedBy, LocalDateTime voidedAt, String voidReason) {
    }

    /**
     * hasRecord 为 false 表示这张单没有批记录（委托生产、未发料，或升级前发料时没有工艺路线）。
     * clearances 只有有效的，作废过的在 voided；materialProblems：发给这张单的料后来被冻结或判了不合格；
     * firstStepOn、lastStepOn：工序记录的起止日期，生产日期要落在里面。
     */
    public record RecordView(Long moId, String moNo, MoStatus moStatus, boolean hasRecord, Integer routingVersionNo, List<StepView> steps,
                             List<ClearanceView> clearances, List<ClearanceView> voided, List<String> missing, List<String> materialProblems,
                             LocalDate firstStepOn, LocalDate lastStepOn) {
    }

    // ---------- 批生产记录 ----------

    /** 自产工单发料前：要有生效的工艺路线，分段生产的要分清工序。没有开关，否则这批没有批生产记录也能一路放行。 */
    @Transactional(readOnly = true)
    public void requireRouting(MfgOrder mo) {
        if (mo.getMoType() == MoType.OWN) {
            routeOf(mo);
        }
    }

    /** 发料时调用：自产工单把工艺路线固化下来。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void createRecord(MfgOrder mo) {
        if (mo.getMoType() != MoType.OWN) {
            return;
        }
        List<RoutingStep> route = routeOf(mo);
        mo.setRoutingVersionId(route.get(0).getVersionId());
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
     * 清场确认。开工前：这个区域不能还有别的单子没清场，锁住区域再查，两张单同时确认也只有一张能成。
     * 完工后：工序全部做完，退料都处理过。做到一半整批报废的单子也要清场，工序不用做完。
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
        String prev = null;
        if (before) {
            requireNotStopped(mo, "开工");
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
        c.setSignedBy(signer.getDisplayName());
        c.setSignedAt(time.now());
        clearances.save(c);
        audit.log(req.phase().getLabel(), mo.getMoNo(), c.getArea() + (prev == null ? "" : "，上批 " + prev) + (scrapped ? "，整批报废后清场" : "")
                + "，确认人 " + signer.getDisplayName(), c.getNote());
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
            throw new BizException("第 " + stepNo + " 道工序已执行，记录不能修改");
        }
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
        String operator = currentUser.usernameOrSystem();
        String detail = s.getName();
        if (s.isRequiresEquipment()) {
            if (req.equipmentId() == null) {
                throw new BizException("第 " + stepNo + " 道工序“" + s.getName() + "”请选择使用的设备");
            }
            Equipment e = equipment.findById(req.equipmentId()).orElseThrow(() -> BizException.notFound("设备"));
            String unusable = equipmentService.unusableReason(e);
            if (unusable != null) {
                throw new BizException(unusable + "，不能用于生产，请换设备或先处理");
            }
            s.setEquipmentId(e.getId());
            detail += "，设备 " + e.getCode();
        }
        Deviation deviation = null;
        if (s.getIpcName() != null) {
            if (req.ipcValue() == null) {
                throw new BizException("请填写过程检验“" + s.getIpcName() + "”的实测值");
            }
            boolean pass = (s.getIpcMin() == null || req.ipcValue().compareTo(s.getIpcMin()) >= 0)
                    && (s.getIpcMax() == null || req.ipcValue().compareTo(s.getIpcMax()) <= 0);
            s.setIpcValue(req.ipcValue());
            s.setIpcPass(pass);
            detail += "，" + s.getIpcName() + " " + plain(req.ipcValue()) + (s.getIpcUnit() == null ? "" : " " + s.getIpcUnit()) + (pass ? "" : "（超限）");
            if (!pass) {
                if (req.note() == null || req.note().isBlank()) {
                    throw new BizException(s.getIpcName() + " 超出限度（" + limits(s) + "），请在备注里写明现场情况");
                }
                deviation = deviationService.createForOrder(mo, s.getName() + "：" + s.getIpcName() + " 超限",
                        "实测 " + plain(req.ipcValue()) + (s.getIpcUnit() == null ? "" : " " + s.getIpcUnit())
                                + "，限度 " + limits(s) + "。现场情况：" + req.note().trim());
                s.setDeviationId(deviation.getId());
                detail += "，偏差 " + deviation.getDeviationNo();
            }
        }
        s.setNote(blankToNull(req.note()));
        s.setOperator(operator);
        s.setDoneAt(time.now());
        s.setStatus(StepStatus.DONE);
        steps.save(s);
        // 料出了问题不拦：料已经投进去了，由质量部门判断；放行时会核对
        List<String> problems = materialProblems(moId);
        audit.log("批记录执行工序", mo.getMoNo(), "第 " + stepNo + " 道：" + detail + (problems.isEmpty() ? "" : "。物料提醒：" + String.join("；", problems)), s.getNote());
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

    // ---------- 内部 ----------

    private MfgOrder requireMo(Long moId) {
        return orders.findById(moId).orElseThrow(() -> BizException.notFound("生产单"));
    }

    /** 写批记录前锁工单：同一工单的工序、清场、复核和完工入库排队执行。 */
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

    /** 召回停产期间已经发料的单子也不能往下做；清场、报废不受影响。 */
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
        List<LocalDate> days = list.stream().map(BatchRecordStep::getDoneAt).filter(java.util.Objects::nonNull).map(LocalDateTime::toLocalDate).sorted().toList();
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
        List<StepView> stepViews = list.stream().map(s -> new StepView(s.getStepNo(), s.getName(), s.getInstruction(), s.isCritical(),
                s.getIpcName(), s.getIpcMin(), s.getIpcMax(), s.getIpcUnit(), s.getStatus(), s.getStatus().getLabel(), s.getIpcValue(),
                s.getIpcPass(), s.getNote(), s.getOperator(), s.getDoneAt(), s.getReviewer(), s.getReviewedAt(), s.getDeviationId(),
                s.getDeviationId() == null ? null : deviations.findById(s.getDeviationId()).map(Deviation::getDeviationNo).orElse(null),
                s.isRequiresEquipment(), s.getEquipmentId() == null ? null : equipment.findById(s.getEquipmentId()).map(e -> e.getCode() + " " + e.getName()).orElse(null))).toList();
        List<ClearanceView> all = clearances.findByMoIdOrderById(mo.getId()).stream()
                .map(c -> new ClearanceView(c.getId(), c.getPhase(), c.getPhase().getLabel(), c.getAreaId(), c.getArea(), c.getPrevProduct(), c.getNote(),
                        c.getSignedBy(), c.getSignedAt(), c.getVoidedBy(), c.getVoidedAt(), c.getVoidReason()))
                .toList();
        StepDates d = dates(list);
        Integer version = mo.getRoutingVersionId() == null ? null : routingVersions.findById(mo.getRoutingVersionId()).map(RoutingVersion::getVersionNo).orElse(null);
        return new RecordView(mo.getId(), mo.getMoNo(), mo.getStatus(), !list.isEmpty(), version, stepViews, all.stream().filter(c -> c.voidedAt() == null).toList(),
                all.stream().filter(c -> c.voidedAt() != null).toList(), missing(mo.getId()), list.isEmpty() || com.cosmetic.scm.security.FormulaAccess.hidden() ? List.of() : materialProblems(mo.getId()), d.first(), d.last());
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
