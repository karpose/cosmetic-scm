package com.cosmetic.scm.oemportal;

import com.cosmetic.scm.common.Qty;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.domain.DelayCause;
import com.cosmetic.scm.domain.FactoryReply;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.rules.OemOrderRule.ReplyState;
import com.cosmetic.scm.production.FactoryReplyService;
import com.cosmetic.scm.production.MoChange;
import com.cosmetic.scm.production.MoFactoryReply;
import com.cosmetic.scm.production.PromiseDates;
import com.cosmetic.scm.domain.rules.ExtLots;
import com.cosmetic.scm.domain.rules.OemQsoRule;
import com.cosmetic.scm.oemqso.OemQsoRepository;
import com.cosmetic.scm.oemqso.OemQsoTerms;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.OemStage;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.production.ProductionService.RequirementView;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 代工厂协同门户：受托厂账号只看到委托给本厂的单子，可以回传进度、提交完工与出厂放行申报。
 * 成品入库仍由品牌方完成（库存进品牌方的仓），入库时采纳申报的数据；不合格的申报可以退回重报。
 */
@Service
@RequiredArgsConstructor
public class OemPortalService {
    private final OemQsoRepository oemQsos;

    private final MfgOrderRepository orders;
    private final OemProgressRepository progress;
    private final OemReportRepository reports;
    private final OemReportMaterialRepository reportMaterials;
    private final OemReportLeftoverRepository reportLeftovers;
    private final ProductionService production;
    private final com.cosmetic.scm.recall.RecallRepository recalls;
    private final com.cosmetic.scm.recall.RecallStopAckRepository stopAcks;
    private final com.cosmetic.scm.inventory.BatchRepository batches;
    private final com.cosmetic.scm.production.MoFactoryReplyRepository factoryReplies;
    private final com.cosmetic.scm.production.MoChangeRepository orderChanges;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** 承诺交期晚于计划，或者比上次承诺晚的，要选 delayCause 并写 note。 */
    public record ProgressReq(@NotNull OemStage stage, LocalDate promiseDate, @Size(max = 300) String note, DelayCause delayCause) {

        public ProgressReq(OemStage stage, LocalDate promiseDate, String note) {
            this(stage, promiseDate, note, null);
        }
    }

    public record MaterialReq(@NotNull Long itemId,
                              @NotBlank(message = "请填写代采原料批号") @Size(max = 60) String extBatchNo,
                              @NotNull @Positive @Qty BigDecimal qty) {
    }

    public record CurrentQso(String name) {}

    @Transactional(readOnly = true)
    public CurrentQso currentQso() {
        Long id = currentUser.portalPartnerId();
        var terms = OemQsoTerms.load(oemQsos, List.of(id)).getOrDefault(id, List.of());
        return new CurrentQso(OemQsoRule.on(terms, time.today()).orElse(null));
    }

    private static final String RETAIN_REQUIRED = "受托厂每批出厂产品都要留样，请填写本厂留样数量";

    public record ReportReq(@NotNull @Positive @Qty BigDecimal actualQty,
                            @NotNull(message = "请选择生产日期") LocalDate mfgDate,
                            @NotBlank(message = "请填写受托厂成品批号") @Size(max = 60) String extBatchNo,
                            @NotBlank(message = "请填写出厂检验报告编号") @Size(max = 60) String releaseReportNo,
                            @NotBlank(message = "请填写质量放行人") @Size(max = 64) String releasedBy,
                            @Size(max = 300) String balanceNote,
                            @jakarta.validation.constraints.AssertTrue(message = "请确认本厂质量安全负责人已审核批准生产和质量记录") boolean qsoReviewed,
                            @NotBlank(message = "请填写本厂质量安全负责人姓名") @Size(max = 64) String qsoReviewer,
                            @NotNull(message = "请选择负责人审核日期") LocalDate qsoReviewedDate,
                            @Valid List<MaterialReq> materials,
                            @NotNull(message = RETAIN_REQUIRED) @Positive(message = RETAIN_REQUIRED) @Qty BigDecimal oemRetainQty,
                            @Size(max = 300) String mfgDateNote,
                            @Valid List<ProductionService.LeftoverReq> leftovers,
                            Boolean moreBatches,
                            @Valid List<ProductionService.LeftoverReq> used) {

        public ReportReq(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, String releaseReportNo, String releasedBy, String balanceNote,
                         boolean qsoReviewed, String qsoReviewer, LocalDate qsoReviewedDate, List<MaterialReq> materials, Integer oemRetainQty,
                         String mfgDateNote, List<ProductionService.LeftoverReq> leftovers) {
            this(actualQty, mfgDate, extBatchNo, releaseReportNo, releasedBy, balanceNote, qsoReviewed, qsoReviewer, qsoReviewedDate, materials, oemRetainQty == null ? null : BigDecimal.valueOf(oemRetainQty),
                    mfgDateNote, leftovers, null, null);
        }

        public ReportReq(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, String releaseReportNo, String releasedBy, String balanceNote,
                         boolean qsoReviewed, String qsoReviewer, LocalDate qsoReviewedDate, List<MaterialReq> materials, Integer oemRetainQty) {
            this(actualQty, mfgDate, extBatchNo, releaseReportNo, releasedBy, balanceNote, qsoReviewed, qsoReviewer, qsoReviewedDate, materials, oemRetainQty, null, null);
        }
    }

    public record ReturnReq(@NotBlank(message = "请写明退回原因") @Size(max = 300) String note) {
    }

    public record ProgressView(Long id, OemStage stage, String stageLabel, LocalDate promiseDate, String note,
                               String createdBy, LocalDateTime createdAt, String delayCauseLabel, boolean offline, String factoryPerson) {
    }

    public record MaterialView(Long itemId, String itemName, String unit, String extBatchNo, BigDecimal qty) {
    }

    public record LeftoverView(Long batchId, String batchNo, String itemName, String unit, BigDecimal qty) {
    }

    public record ReportView(Long id, OemReportStatus status, String statusLabel, BigDecimal actualQty, BigDecimal oemRetainQty,
                             LocalDate mfgDate, String extBatchNo, String releaseReportNo, String releasedBy,
                             boolean qsoReviewed, String qsoReviewer, LocalDate qsoReviewedDate, OemQsoTerms.Review qsoReview,
                             String balanceNote, List<MaterialView> materials, String submittedBy,
                             LocalDateTime submittedAt, String reviewedBy, LocalDateTime reviewedAt, String reviewNote,
                             String mfgDateNote, String acceptDiff, String acceptNote, List<LeftoverView> leftovers,
                             boolean moreBatches, List<LeftoverView> used, String batchNo) {
    }

    /** 门户看到的委托单：只有本厂需要的信息。 */
    public record OemOrderView(Long id, String moNo, String fgCode, String fgName, BigDecimal plannedQty,
                               LocalDate plannedDate, LocalDate issuedOn, MoStatus status, String statusLabel, String outBatchNo,
                               OemStage stage, String stageLabel, LocalDate promiseDate, LocalDate firstPromiseDate, boolean promisePassed,
                               List<RequirementView> requirements, List<ProgressView> progress,
                               List<ReportView> reports, List<RecallStopView> recallStops,
                               BigDecimal doneQty, int revisionNo, ReplyState replyState, String replyStateLabel,
                               List<RevisionView> revisions, List<FactoryReplyView> replies, ReworkTask rework,
                               com.cosmetic.scm.domain.MoStage workStage, String workLabel, String unit, String productName,
                               com.cosmetic.scm.domain.ShelfFrom shelfFrom) {
    }

    /** 返工单要做什么：原来的批号、返工方案和控制文件编号。 */
    public record ReworkTask(String batchNo, String extBatchNo, LocalDate mfgDate, LocalDate expDate, String reason, String plan, String docNo) {
        static ReworkTask of(ProductionService.ReworkView r) {
            return r == null ? null : new ReworkTask(r.batchNo(), r.extBatchNo(), r.mfgDate(), r.expDate(), r.reason(), r.plan(), r.docNo());
        }
    }

    /** 委托单的一版：改了什么。不带品牌方内部写的变更原因。 */
    public record RevisionView(int revisionNo, String text, LocalDateTime at) {
    }

    /** 本厂回复过的内容和品牌方的答复。 */
    public record FactoryReplyView(int revisionNo, String replyLabel, String note, boolean offline, String createdBy, LocalDateTime createdAt,
                                   String handledNote, LocalDateTime handledAt) {
    }

    public record OrderReplyReq(@NotNull(message = "请选择接单或提出异议") FactoryReply reply, @Size(max = 300) String note,
                                LocalDate promiseDate, DelayCause delayCause) {
    }

    /** 召回停产通知（检查要点第 24 项）：这张单的成品正在召回、已停止生产，受托厂要确认收到。 */
    public record RecallStopView(Long recallId, String recallNo, String batchNo, String reason, LocalDateTime openedAt,
                                 LocalDateTime ackedAt, String ackedBy, String ackNote, boolean offline, String receiver) {
    }

    public record StopAckReq(@Size(max = 300) String note) {
    }

    /** 品牌方在生产页看到的协同记录。 */
    public record OemTrail(List<ProgressView> progress, List<ReportView> reports) {
    }

    // ---------- 门户 ----------

    @Transactional(readOnly = true)
    public List<OemOrderView> myOrders() {
        Long factoryId = currentUser.portalPartnerId();
        List<MfgOrder> list = orders.findByFactoryIdAndMoTypeOrderByIdDesc(factoryId, MoType.OEM).stream().filter(MfgOrder::visibleToFactory).toList();
        Map<Long, List<ProgressView>> pm = progressOf(list.stream().map(MfgOrder::getId).toList());
        Map<Long, List<ReportView>> rm = reportsOf(list.stream().map(MfgOrder::getId).toList(), null);
        Map<Long, List<RecallStopView>> sm = recallStopsOf(list);
        List<Long> ids = list.stream().map(MfgOrder::getId).toList();
        Map<Long, List<MoFactoryReply>> replyMap = ids.isEmpty() ? Map.of() : factoryReplies.findByMoIdInOrderById(ids).stream()
                .collect(Collectors.groupingBy(MoFactoryReply::getMoId));
        Map<Long, List<MoChange>> changeMap = ids.isEmpty() ? Map.of() : orderChanges.findByMoIdInAndStatusOrderById(ids, PoChangeStatus.APPLIED).stream()
                .filter(c -> c.getRevisionNo() > 1).collect(Collectors.groupingBy(MoChange::getMoId));
        LocalDate today = time.today();
        List<OemOrderView> out = new ArrayList<>();
        for (MfgOrder m : list) {
            ProductionService.MoDetail d = production.detail(m.getId());
            List<ProgressView> pv = pm.getOrDefault(m.getId(), List.of());
            ProgressView lastStage = pv.stream().filter(p -> p.stage() != OemStage.NOTE).reduce((a, b) -> b).orElse(null);
            List<MoFactoryReply> rs = replyMap.getOrDefault(m.getId(), List.of());
            out.add(new OemOrderView(m.getId(), m.getMoNo(), d.mo().fgCode(), d.mo().fgName(), m.getPlannedQty(),
                    m.getPlannedDate(), d.mo().issuedOn(), m.getStatus(), m.getStatus().getLabel(), d.mo().outBatchNo(),
                    lastStage == null ? null : lastStage.stage(), lastStage == null ? "待接单" : lastStage.stageLabel(),
                    m.getPromisedDate(), m.getFirstPromisedDate(), m.getPromisedDate() != null && m.getPromisedDate().isBefore(today), d.requirements().stream().map(r -> r.forFactory(m.getStatus() == MoStatus.PLANNED)).toList(), pv, rm.getOrDefault(m.getId(), List.of()), sm.getOrDefault(m.getId(), List.of()),
                    m.getActualQty(), m.getRevisionNo(), d.mo().replyState(), d.mo().replyStateLabel(),
                    changeMap.getOrDefault(m.getId(), List.of()).stream().map(c -> new RevisionView(c.getRevisionNo(), c.text(),
                            c.getDecidedAt() == null ? c.getRequestedAt() : c.getDecidedAt())).toList(),
                    rs.stream().map(r -> new FactoryReplyView(r.getRevisionNo(), r.getReply().getLabel(), r.getNote(), r.isOffline(), r.getCreatedBy(), r.getCreatedAt(),
                            r.getHandledNote(), r.getHandledAt())).toList(), ReworkTask.of(d.mo().rework()),
                    m.getStage(), m.getStage().getLabel(), d.mo().unit(), d.mo().productName(), d.mo().shelfFrom()));
        }
        return out;
    }

    @Transactional
    public OemOrderView addProgress(Long moId, ProgressReq req) {
        MfgOrder mo = mineLocked(moId);
        if (mo.getStatus() != MoStatus.PLANNED && mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " " + mo.getStatus().getLabel() + "，不再回传进度");
        }
        if (req.stage() == OemStage.NOTE && (req.note() == null || req.note().isBlank())) {
            throw new BizException("请填写备注内容");
        }
        // 发料前的核对（召回停产、停止委托、注册证、生产一致性）都在品牌方发料时做，没发料就开工等于绕过去
        if (mo.getStatus() == MoStatus.PLANNED && (req.stage() == OemStage.PRODUCING || req.stage() == OemStage.TESTING)) {
            throw new BizException("品牌方还没有发料，不能回传“" + req.stage().getLabel() + "”。可以先回传“已排产”和承诺交期");
        }
        if (req.stage() == OemStage.PRODUCING) {
            com.cosmetic.scm.recall.RecallStops.activeFor(recalls, lookup.itemMap(), mo).stream().findFirst().ifPresent(r -> {
                throw new BizException("这个产品正在召回（" + r.getRecallNo() + "），品牌方已通知停止生产，不能回传“生产中”。恢复生产要等品牌方解除停产");
            });
        }
        MoFactoryReply last = factoryReplies.findFirstByMoIdOrderByIdDesc(mo.getId()).orElse(null);
        ReplyState state = MoFactoryReply.state(mo, last);
        OemProgress p = new OemProgress();
        p.setMoId(mo.getId());
        p.setStage(req.stage());
        p.setNote(blankToNull(req.note()));
        requireForward(mo, state, p);
        String promise = PromiseDates.apply(mo, p, req.promiseDate(), req.delayCause(), time.today());
        orders.save(mo);
        p.setCreatedBy(currentUser.usernameOrSystem());
        p.setCreatedAt(time.now());
        progress.save(p);
        // 回传“已接单”就是确认现在这一版；没改过的单子，直接回传排产、生产也说明已经接单
        if (state != ReplyState.CONFIRMED && (req.stage() == OemStage.CONFIRMED || (req.stage() != OemStage.NOTE && last == null && mo.getRevisionNo() == 1))) {
            factoryReplies.save(MoFactoryReply.of(mo, FactoryReply.CONFIRMED, p.getNote(), p.getCreatedBy(), p.getCreatedAt()));
        }
        audit.log("受托厂回传进度", mo.getMoNo(), req.stage().getLabel() + promise, p.getNote());
        return single(mo);
    }

    /** 进度往回退要写说明。分批完工后做下一批的、品牌方改单后重新接单的不算往回退。 */
    private void requireForward(MfgOrder mo, ReplyState state, OemProgress p) {
        if (p.getStage() == OemStage.NOTE || p.getNote() != null || mo.partlyDone() || (p.getStage() == OemStage.CONFIRMED && state != ReplyState.CONFIRMED)) {
            return;
        }
        progress.findByMoIdInOrderByIdAsc(List.of(mo.getId())).stream().map(OemProgress::getStage).filter(s -> s != OemStage.NOTE)
                .reduce((a, b) -> b).filter(before -> before.compareTo(p.getStage()) > 0).ifPresent(before -> {
                    throw new BizException("上次回传的是“" + before.getLabel() + "”，改回“" + p.getStage().getLabel() + "”请在说明里写清原因");
                });
    }

    /** 对委托单现在这一版接单，或者提出异议。提了异议的，品牌方处理以前不会发料。 */
    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public OemOrderView replyOrder(Long moId, OrderReplyReq req) {
        MfgOrder mo = mineLocked(moId);
        FactoryReplyService.requireRepliable(mo, factoryReplies.findFirstByMoIdOrderByIdDesc(moId).orElse(null), req.reply());
        String note = blankToNull(req.note());
        if (req.reply() == FactoryReply.DISPUTED && note == null) {
            throw new BizException("请写清对什么有异议，例如数量做不了、交期来不及");
        }
        MoFactoryReply r = MoFactoryReply.of(mo, req.reply(), note, currentUser.usernameOrSystem(), time.now());
        factoryReplies.save(r);
        String promise = "";
        if (req.reply() == FactoryReply.CONFIRMED) {
            boolean first = progress.findByMoIdInOrderByIdAsc(List.of(moId)).stream().noneMatch(p -> p.getStage() != OemStage.NOTE);
            OemProgress p = new OemProgress();
            p.setMoId(moId);
            p.setStage(first ? OemStage.CONFIRMED : OemStage.NOTE);
            p.setNote(note);
            p.setCreatedBy(r.getCreatedBy());
            p.setCreatedAt(r.getCreatedAt());
            promise = PromiseDates.apply(mo, p, req.promiseDate(), req.delayCause(), time.today());
            orders.save(mo);
            if (first || !promise.isEmpty()) {
                progress.save(p);
            }
        }
        audit.log(req.reply() == FactoryReply.CONFIRMED ? "受托厂确认委托单" : "受托厂提出异议", mo.getMoNo(), "第 " + mo.getRevisionNo() + " 版" + promise, note);
        return single(mo);
    }

    /** 确认收到召回停产通知。先锁本厂的委托单（事务第一句），再核对这张单确实在停产范围内。 */
    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public OemOrderView ackRecallStop(Long moId, Long recallId, StopAckReq req) {
        MfgOrder mo = mineLocked(moId);
        if (mo.getStatus() != MoStatus.PLANNED && mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " " + mo.getStatus().getLabel() + "，不需要确认停产通知");
        }
        com.cosmetic.scm.recall.Recall r = recalls.findById(recallId)
                .filter(x -> x.stopActive() && com.cosmetic.scm.recall.RecallStops.affects(lookup.item(x.getItemId()), mo))
                .orElseThrow(() -> BizException.notFound("停产通知"));
        if (stopAcks.findByRecallIdAndMoId(r.getId(), mo.getId()).isPresent()) {
            throw new BizException(mo.getMoNo() + " 已确认过这次停产通知");
        }
        com.cosmetic.scm.recall.RecallStopAck a = new com.cosmetic.scm.recall.RecallStopAck();
        a.setRecallId(r.getId());
        a.setMoId(mo.getId());
        a.setFactoryId(mo.getFactoryId());
        a.setNote(req == null ? null : blankToNull(req.note()));
        a.setAckedBy(currentUser.usernameOrSystem());
        a.setAckedAt(time.now());
        stopAcks.save(a);
        audit.log("受托厂确认停产通知", mo.getMoNo(), "召回 " + r.getRecallNo(), a.getNote());
        return single(mo);
    }

    /** 本厂还没完成的委托单里，成品正在停产召回的，带上确认情况。 */
    private Map<Long, List<RecallStopView>> recallStopsOf(List<MfgOrder> list) {
        List<MfgOrder> open = list.stream().filter(m -> m.getStatus() == MoStatus.PLANNED || m.getStatus() == MoStatus.ISSUED).toList();
        if (open.isEmpty()) {
            return Map.of();
        }
        List<com.cosmetic.scm.recall.Recall> stops = recalls.findAllActiveStops();
        if (stops.isEmpty()) {
            return Map.of();
        }
        Map<Long, Item> im = lookup.itemMap();
        Map<String, com.cosmetic.scm.recall.RecallStopAck> acks = new java.util.HashMap<>();
        stopAcks.findByRecallIdIn(stops.stream().map(com.cosmetic.scm.recall.Recall::getId).toList())
                .forEach(a -> acks.put(a.getRecallId() + "/" + a.getMoId(), a));
        Map<Long, String> batchNos = batches.findAllById(stops.stream().map(com.cosmetic.scm.recall.Recall::getBatchId).distinct().toList()).stream()
                .collect(java.util.stream.Collectors.toMap(com.cosmetic.scm.inventory.Batch::getId, com.cosmetic.scm.inventory.Batch::getBatchNo));
        Map<Long, List<RecallStopView>> out = new java.util.HashMap<>();
        for (MfgOrder m : open) {
            for (com.cosmetic.scm.recall.Recall r : stops) {
                if (!com.cosmetic.scm.recall.RecallStops.affects(im.get(r.getItemId()), m)) continue;
                com.cosmetic.scm.recall.RecallStopAck a = acks.get(r.getId() + "/" + m.getId());
                String batchNo = batchNos.get(r.getBatchId());
                out.computeIfAbsent(m.getId(), k -> new ArrayList<>()).add(new RecallStopView(r.getId(), r.getRecallNo(), batchNo, r.getReason(),
                        r.getOpenedAt(), a == null ? null : a.getAckedAt(), a == null ? null : a.getAckedBy(), a == null ? null : a.getNote(),
                        a != null && a.getMethod() != com.cosmetic.scm.domain.StopNoticeMethod.PORTAL, a == null ? null : a.getReceiver()));
            }
        }
        return out;
    }

    /** 提交完工与出厂放行申报。校验口径和品牌方完工入库一致，避免申报了却入不了库。 */
    @Transactional
    public OemOrderView submitReport(Long moId, ReportReq req) {
        MfgOrder mo = mineLocked(moId);
        // 出厂的半成品也要逐批留样（GMP 第十八条第三款），按重量填；成品按件
        if (!mo.bulk() && req.oemRetainQty().stripTrailingZeros().scale() > 0) {
            throw new BizException("本厂留样数量按件填，请填整数");
        }
        if (req.oemRetainQty().compareTo(req.actualQty()) >= 0) {
            throw new BizException("本厂留样数量要少于实际产量，请核对");
        }
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getStatus() == MoStatus.PLANNED
                    ? "品牌方还没有发料，暂不能申报完工" : mo.getMoNo() + " " + mo.getStatus().getLabel() + "，不能再申报完工");
        }
        if (reports.findFirstByMoIdAndStatus(mo.getId(), OemReportStatus.SUBMITTED).isPresent()) {
            throw new BizException("已有一份申报等待品牌方确认，请勿重复提交");
        }
        if (req.mfgDate().isAfter(time.today())) {
            throw new BizException("生产日期不能晚于今天");
        }
        ProductionService.requireDateNote(mo, req.mfgDate(), req.mfgDateNote());
        if (!req.qsoReviewed() || req.qsoReviewer() == null || req.qsoReviewer().isBlank() || req.qsoReviewedDate() == null) {
            throw new BizException("请确认本厂质量安全负责人已审核批准生产和质量记录，并填写审核人和审核日期");
        }
        if (req.qsoReviewedDate().isAfter(time.today()) || req.qsoReviewedDate().isBefore(req.mfgDate())) {
            throw new BizException("负责人审核日期不能早于生产日期，也不能晚于今天");
        }
        boolean more = Boolean.TRUE.equals(req.moreBatches());
        BigDecimal total = mo.getActualQty() == null ? req.actualQty() : mo.getActualQty().add(req.actualQty());
        if (req.balanceNote() == null || req.balanceNote().isBlank()) {
            ProductionService.yieldProblem(total, mo.getPlannedQty(), more, mo.getActualQty() == null).ifPresent(p -> {
                throw new BizException(p + "，请填写物料平衡说明");
            });
        }
        List<MaterialReq> mats = req.materials() == null ? List.of() : req.materials();
        ExtLots.problem(mats.stream().map(m -> new ExtLots.Lot(m.itemId(), m.extBatchNo(), m.qty())).toList(), production.factorySupplied(mo.getId()), !mo.rework())
                .ifPresent(m -> {
                    throw new BizException(m);
                });
        List<ProductionService.LeftoverReq> leftovers = req.leftovers() == null ? List.of() : req.leftovers();
        List<ProductionService.LeftoverReq> used = req.used() == null ? List.of() : req.used();
        production.requireBatchMaterials(mo.getId(), more, leftovers, used);

        OemReport rep = new OemReport();
        rep.setMoId(mo.getId());
        rep.setStatus(OemReportStatus.SUBMITTED);
        rep.setActualQty(req.actualQty());
        rep.setOemRetainQty(req.oemRetainQty());
        rep.setMfgDate(req.mfgDate());
        rep.setExtBatchNo(req.extBatchNo().trim());
        rep.setReleaseReportNo(req.releaseReportNo().trim());
        rep.setQsoReviewed(true);
        rep.setQsoReviewer(req.qsoReviewer().strip());
        rep.setQsoReviewedDate(req.qsoReviewedDate());
        rep.setReleasedBy(req.releasedBy().trim());
        rep.setBalanceNote(blankToNull(req.balanceNote()));
        rep.setMfgDateNote(blankToNull(req.mfgDateNote()));
        rep.setMoreBatches(more);
        rep.setSubmittedBy(currentUser.usernameOrSystem());
        rep.setSubmittedAt(time.now());
        reports.save(rep);
        for (MaterialReq m : mats) {
            OemReportMaterial rm = new OemReportMaterial();
            rm.setReportId(rep.getId());
            rm.setItemId(m.itemId());
            rm.setExtBatchNo(m.extBatchNo().trim());
            rm.setQty(m.qty());
            reportMaterials.save(rm);
        }
        saveMaterials(rep, leftovers, OemReportLeftover.LEFT);
        saveMaterials(rep, used, OemReportLeftover.USED);
        audit.log("受托厂完工申报", mo.getMoNo(), "产量 " + plain(req.actualQty()) + (more ? "（还有后续批次）" : "") + "，本厂留样 " + plain(req.oemRetainQty())
                + "，成品批号 " + rep.getExtBatchNo()
                + (leftovers.isEmpty() ? "" : "，留厂余料 " + leftovers.size() + " 批")
                + (rep.getMfgDateNote() == null ? "" : "，生产日期 " + rep.getMfgDate() + "（" + rep.getMfgDateNote() + "）")
                + "，出厂报告 " + rep.getReleaseReportNo() + "，放行人 " + rep.getReleasedBy()
                + "，生产和质量记录由本厂质量安全负责人 " + rep.getQsoReviewer() + " 于 " + rep.getQsoReviewedDate() + " 审核批准", rep.getBalanceNote());
        return single(mo);
    }

    private void saveMaterials(OemReport rep, List<ProductionService.LeftoverReq> lines, String kind) {
        for (ProductionService.LeftoverReq l : lines) {
            OemReportLeftover rl = new OemReportLeftover();
            rl.setReportId(rep.getId());
            rl.setBatchId(l.batchId());
            rl.setQty(l.qty());
            rl.setKind(kind);
            reportLeftovers.save(rl);
        }
    }

    // ---------- 品牌方 ----------

    @Transactional(readOnly = true)
    public OemTrail trail(Long moId) {
        List<Long> ids = List.of(moId);
        Long factoryId = orders.findById(moId).filter(m -> m.getMoType() == MoType.OEM)
                .map(MfgOrder::getFactoryId).orElse(null);
        return new OemTrail(progressOf(ids).getOrDefault(moId, List.of()), reportsOf(ids, factoryId).getOrDefault(moId, List.of()));
    }

    @Transactional
    public OemTrail returnReport(Long moId, ReturnReq req) {
        MfgOrder mo = orders.lockById(moId).orElseThrow(() -> BizException.notFound("委托单"));
        OemReport rep = reports.findFirstByMoIdAndStatus(moId, OemReportStatus.SUBMITTED)
                .orElseThrow(() -> new BizException("没有待确认的受托厂申报"));
        rep.setStatus(OemReportStatus.RETURNED);
        rep.setReviewedBy(currentUser.usernameOrSystem());
        rep.setReviewedAt(time.now());
        rep.setReviewNote(req.note().trim());
        reports.save(rep);
        audit.log("退回受托厂申报", mo.getMoNo(), "", rep.getReviewNote());
        return trail(moId);
    }

    // ---------- 内部 ----------

    /** 只能操作委托给本厂的委托单；别人的单子一律当作不存在。 */
    private MfgOrder mine(Long moId) {
        Long factoryId = currentUser.portalPartnerId();
        return orders.findById(moId)
                .filter(m -> m.getMoType() == MoType.OEM && factoryId.equals(m.getFactoryId()) && m.visibleToFactory())
                .orElseThrow(() -> BizException.notFound("委托单"));
    }

    private MfgOrder mineLocked(Long moId) {
        var locked = orders.lockById(moId);
        Long factoryId = currentUser.portalPartnerId();
        return locked.filter(m -> m.getMoType() == MoType.OEM && factoryId.equals(m.getFactoryId()) && m.visibleToFactory())
                .orElseThrow(() -> BizException.notFound("委托单"));
    }

    private OemOrderView single(MfgOrder mo) {
        return myOrders().stream().filter(o -> o.id().equals(mo.getId())).findFirst()
                .orElseThrow(() -> BizException.notFound("委托单"));
    }

    private Map<Long, List<ProgressView>> progressOf(List<Long> moIds) {
        if (moIds.isEmpty()) {
            return Map.of();
        }
        return progress.findByMoIdInOrderByIdAsc(moIds).stream().collect(Collectors.groupingBy(OemProgress::getMoId,
                Collectors.mapping(p -> new ProgressView(p.getId(), p.getStage(), p.getStage().getLabel(), p.getPromiseDate(),
                        p.getNote(), p.getCreatedBy(), p.getCreatedAt(), p.getDelayCause() == null ? null : p.getDelayCause().getLabel(),
                        p.isOffline(), p.getFactoryPerson()), Collectors.toList())));
    }

    private Map<Long, List<ReportView>> reportsOf(List<Long> moIds, Long factoryId) {
        if (moIds.isEmpty()) {
            return Map.of();
        }
        List<OemReport> list = reports.findByMoIdInOrderByIdAsc(moIds);
        if (list.isEmpty()) {
            return Map.of();
        }
        Map<Long, Item> im = lookup.itemMap();
        // 只有品牌方审核单张委托单时才返回核对结果。
        var terms = factoryId == null ? null : OemQsoTerms.load(oemQsos, List.of(factoryId)).getOrDefault(factoryId, List.of());
        Map<Long, List<MaterialView>> mm = reportMaterials.findByReportIdIn(list.stream().map(OemReport::getId).toList())
                .stream().collect(Collectors.groupingBy(OemReportMaterial::getReportId, Collectors.mapping(m -> {
                    Item i = im.get(m.getItemId());
                    return new MaterialView(i.getId(), i.getName(), i.getUnit(), m.getExtBatchNo(), m.getQty());
                }, Collectors.toList())));
        List<OemReportLeftover> left = reportLeftovers.findByReportIdIn(list.stream().map(OemReport::getId).toList());
        Map<Long, com.cosmetic.scm.inventory.Batch> bm = left.isEmpty() ? Map.of()
                : batches.findAllById(left.stream().map(OemReportLeftover::getBatchId).distinct().toList()).stream()
                        .collect(Collectors.toMap(com.cosmetic.scm.inventory.Batch::getId, b -> b));
        Map<Long, List<LeftoverView>> lm = byReport(left, OemReportLeftover.LEFT, bm, im);
        Map<Long, List<LeftoverView>> um = byReport(left, OemReportLeftover.USED, bm, im);
        Map<Long, String> outNos = batches.findAllById(list.stream().map(OemReport::getBatchId).filter(java.util.Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(com.cosmetic.scm.inventory.Batch::getId, com.cosmetic.scm.inventory.Batch::getBatchNo));
        return list.stream().collect(Collectors.groupingBy(OemReport::getMoId, Collectors.mapping(r -> new ReportView(
                r.getId(), r.getStatus(), r.getStatus().getLabel(), r.getActualQty(), r.getOemRetainQty() == null ? null : new BigDecimal(plain(r.getOemRetainQty())), r.getMfgDate(), r.getExtBatchNo(),
                r.getReleaseReportNo(), r.getReleasedBy(), r.isQsoReviewed(), r.getQsoReviewer(), r.getQsoReviewedDate(),
                terms == null ? null : OemQsoTerms.review(terms, r), r.getBalanceNote(), mm.getOrDefault(r.getId(), List.of()),
                r.getSubmittedBy(), r.getSubmittedAt(), r.getReviewedBy(), r.getReviewedAt(), r.getReviewNote(),
                r.getMfgDateNote(), r.getAcceptDiff(), r.getAcceptNote(), lm.getOrDefault(r.getId(), List.of()),
                r.isMoreBatches(), um.getOrDefault(r.getId(), List.of()), r.getBatchId() == null ? null : outNos.get(r.getBatchId())),
                Collectors.toList())));
    }

    private static Map<Long, List<LeftoverView>> byReport(List<OemReportLeftover> lines, String kind, Map<Long, com.cosmetic.scm.inventory.Batch> bm, Map<Long, Item> im) {
        return lines.stream().filter(l -> kind.equals(l.getKind())).collect(Collectors.groupingBy(OemReportLeftover::getReportId, Collectors.mapping(l -> {
            com.cosmetic.scm.inventory.Batch b = bm.get(l.getBatchId());
            Item i = im.get(b.getItemId());
            return new LeftoverView(b.getId(), b.getBatchNo(), i.getName(), i.getUnit(), l.getQty());
        }, Collectors.toList())));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
