package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 委外生产执行协同（V112）：
 * 1) 产前首件确认（受托厂门户提交 -> 品牌方 QA/QSO 审核放行）
 * 2) 委外成品发运通知单 ASN（受托厂门户登记发货/物流温控 -> 品牌方签收）
 * 3) 受托厂门户发起寄存仓余料退回或就地销毁申请 -> 品牌方审批（余料退回可指定自有仓直接执行调拨）
 * 4) 受托厂绩效周期快照归档（复用 {@link FactoryPerformance} 权威指标）与门户改进通报确认
 */
@Service
@RequiredArgsConstructor
public class OemExecutionService {

    private final OemFirstArticleRepository firstArticles;
    private final OemShipmentRepository shipments;
    private final OemDisposalRequestRepository disposalRequests;
    private final OemPerfSnapshotRepository perfSnapshots;
    private final MfgOrderRepository orders;
    private final BatchRepository batches;
    private final WarehouseRepository warehouses;
    private final ConsignmentStock consignment;
    private final FactoryPerformance performance;
    private final OemDisposalService oemDisposalService;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    // ---------- DTOs ----------

    public record FirstArticleReq(@NotNull(message = "请选择委托单") Long moId,
                                  @NotNull(message = "请填写首件抽检数量") @DecimalMin(value = "0.0001", message = "首件数量必须大于 0") BigDecimal sampleQty,
                                  boolean packagingOk, boolean codingOk, boolean netContentOk, boolean sealingOk, boolean appearanceOk,
                                  @Size(max = 1000, message = "说明最多 1000 字") String note) {
    }

    public record ReviewReq(boolean approved, @Size(max = 500, message = "审核意见最多 500 字") String note, Long toWarehouseId) {
        public ReviewReq(boolean approved, String note) {
            this(approved, note, null);
        }
    }

    public record FirstArticleView(Long id, String checkNo, Long moId, String moNo, Long factoryId, String factoryName,
                                   String fgCode, String fgName, BigDecimal sampleQty,
                                   boolean packagingOk, boolean codingOk, boolean netContentOk, boolean sealingOk, boolean appearanceOk,
                                   String note, String status, String statusLabel,
                                   String submittedBy, LocalDateTime submittedAt, String reviewedBy, LocalDateTime reviewedAt, String reviewNote) {
    }

    public record ShipmentReq(@NotNull(message = "请选择委托单") Long moId,
                              @Size(max = 60) String extBatchNo,
                              @NotNull(message = "请填写发货数量") @DecimalMin(value = "0.0001", message = "发货数量必须大于 0") BigDecimal shipQty,
                              Integer cartonCount, Integer palletCount,
                              @NotBlank(message = "请填写承运物流商") @Size(max = 100) String carrier,
                              @NotBlank(message = "请填写运单号") @Size(max = 100) String trackingNo,
                              @Size(max = 40) String vehicleNo,
                              @NotNull(message = "请选择发货日期") LocalDate shipDate,
                              LocalDate expectedArrival,
                              @Size(max = 100) String tempCondition,
                              @Size(max = 500) String note) {
    }

    public record ReceiveReq(@Size(max = 500, message = "签收说明最多 500 字") String note) {
    }

    public record ShipmentView(Long id, String shipNo, Long moId, String moNo, Long factoryId, String factoryName,
                               String fgCode, String fgName, String extBatchNo, BigDecimal shipQty, Integer cartonCount, Integer palletCount,
                               String carrier, String trackingNo, String vehicleNo, LocalDate shipDate, LocalDate expectedArrival,
                               String tempCondition, String note, String status, String statusLabel,
                               String shippedBy, LocalDateTime shippedAt, String receivedBy, LocalDateTime receivedAt, String receiveNote) {
    }

    public record ConsignBatchView(Long warehouseId, String warehouseName, Long batchId, String batchNo,
                                   String itemCode, String itemName, String unit, BigDecimal onHand) {
    }

    public record DisposalRequestReq(@NotBlank(message = "请选择申请类型") String kind,
                                     @NotNull(message = "请选择批次") Long batchId,
                                     @NotNull(message = "请填写数量") @DecimalMin(value = "0.0001", message = "数量必须大于 0") BigDecimal qty,
                                     @NotBlank(message = "请填写申请原因") @Size(max = 500) String reason,
                                     @Size(max = 300) String methodNote) {
    }

    public record DisposalRequestView(Long id, String requestNo, Long factoryId, String factoryName, Long warehouseId, String warehouseName,
                                      String kind, String kindLabel, Long batchId, String batchNo, String itemCode, String itemName, String unit,
                                      BigDecimal qty, String reason, String methodNote, String status, String statusLabel,
                                      String requestedBy, LocalDateTime requestedAt, String reviewedBy, LocalDateTime reviewedAt, String reviewNote) {
    }

    public record PerfSnapshotReq(@NotBlank(message = "请填写考核周期，如 2026-Q4") @Size(max = 32) String periodLabel,
                                  @NotNull(message = "请选择周期开始日期") LocalDate periodFrom,
                                  @NotNull(message = "请选择周期结束日期") LocalDate periodTo,
                                  @NotNull(message = "请选择受托生产企业") Long factoryId,
                                  BigDecimal passRatePct, BigDecimal onTimeRatePct, BigDecimal overuseRatePct,
                                  Integer score, @Size(max = 8) String grade,
                                  @Size(max = 1000) String improvementNote) {
    }

    public record PublishReq(@Size(max = 1000, message = "改进要求最多 1000 字") String improvementNote) {
    }

    public record AckNoteReq(@NotBlank(message = "请填写受托厂确认与改进计划") @Size(max = 500, message = "说明最多 500 字") String note) {
    }

    public record PerfSnapshotView(Long id, String periodLabel, LocalDate periodFrom, LocalDate periodTo, Long factoryId, String factoryName,
                                   BigDecimal passRatePct, BigDecimal onTimeRatePct, BigDecimal overuseRatePct, Integer score, String grade,
                                   boolean publishedToOem, String improvementNote, String publishedBy, LocalDateTime publishedAt,
                                   String oemAckNote, String oemAckedBy, LocalDateTime oemAckedAt, String createdBy, LocalDateTime createdAt) {
    }

    // ---------- 1. 产前首件确认 ----------

    @Transactional(readOnly = true)
    public List<FirstArticleView> listFirstArticles() {
        return firstArticleViews(firstArticles.findTop200ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<FirstArticleView> listAllFirstArticles() {
        return firstArticleViews(firstArticles.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<FirstArticleView> pendingFirstArticles() {
        return firstArticleViews(firstArticles.findByStatusOrderByIdAsc("PENDING"));
    }

    @Transactional(readOnly = true)
    public List<FirstArticleView> portalFirstArticles() {
        Long factoryId = currentUser.portalPartnerId();
        return firstArticleViews(firstArticles.findByFactoryIdOrderByIdDesc(factoryId));
    }

    @LocksFirst
    @Transactional
    public FirstArticleView portalSubmitFirstArticle(FirstArticleReq req) {
        MfgOrder mo = orders.lockById(req.moId()).orElseThrow(() -> BizException.notFound("委托单"));
        Long factoryId = currentUser.portalPartnerId();
        if (mo.getMoType() != MoType.OEM || !factoryId.equals(mo.getFactoryId()) || !mo.visibleToFactory()) {
            throw BizException.notFound("委托单");
        }
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException("委托单 " + mo.getMoNo() + " 当前为" + mo.getStatus().getLabel() + "，需在发料生产中状态提交首件确认");
        }
        OemFirstArticle fa = new OemFirstArticle();
        fa.setCheckNo(docNo.next("SJ", time.today()));
        fa.setMoId(mo.getId());
        fa.setFactoryId(factoryId);
        fa.setSampleQty(req.sampleQty());
        fa.setPackagingOk(req.packagingOk());
        fa.setCodingOk(req.codingOk());
        fa.setNetContentOk(req.netContentOk());
        fa.setSealingOk(req.sealingOk());
        fa.setAppearanceOk(req.appearanceOk());
        fa.setNote(blankToNull(req.note()));
        fa.setStatus("PENDING");
        fa.setSubmittedBy(currentUser.usernameOrSystem());
        fa.setSubmittedAt(time.now());
        firstArticles.save(fa);
        audit.log("受托厂提交首件确认", fa.getCheckNo(), "委托单 " + mo.getMoNo() + "，抽检 " + fa.getSampleQty(), fa.getNote());
        return firstArticleViews(List.of(fa)).get(0);
    }

    @LocksFirst
    @Transactional
    public FirstArticleView reviewFirstArticle(Long id, ReviewReq req) {
        OemFirstArticle fa = firstArticles.lockById(id).orElseThrow(() -> BizException.notFound("首件确认记录"));
        if (!"PENDING".equals(fa.getStatus())) {
            throw new BizException("首件确认 " + fa.getCheckNo() + " 当前状态不能重复审核");
        }
        if (req.approved() && !(fa.isPackagingOk() && fa.isCodingOk() && fa.isNetContentOk() && fa.isSealingOk() && fa.isAppearanceOk())) {
            throw new BizException("首件 5 项核对未全部合格，不能审核放行，请驳回整改");
        }
        if (!req.approved() && (req.note() == null || req.note().isBlank())) {
            throw new BizException("驳回首件时请填写不合格原因与整改要求");
        }
        fa.setStatus(req.approved() ? "APPROVED" : "REJECTED");
        fa.setReviewedBy(currentUser.usernameOrSystem());
        fa.setReviewedAt(time.now());
        fa.setReviewNote(blankToNull(req.note()));
        firstArticles.save(fa);
        audit.log(req.approved() ? "首件确认放行" : "首件确认驳回", fa.getCheckNo(), "审核人 " + fa.getReviewedBy(), fa.getReviewNote());
        return firstArticleViews(List.of(fa)).get(0);
    }

    // ---------- 2. 委外成品发运通知单（ASN） ----------

    @Transactional(readOnly = true)
    public List<ShipmentView> listShipments() {
        return shipmentViews(shipments.findTop200ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ShipmentView> listAllShipments() {
        return shipmentViews(shipments.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ShipmentView> inTransitShipments() {
        return shipmentViews(shipments.findByStatusOrderByIdAsc("IN_TRANSIT"));
    }

    @Transactional(readOnly = true)
    public List<ShipmentView> portalShipments() {
        Long factoryId = currentUser.portalPartnerId();
        return shipmentViews(shipments.findByFactoryIdOrderByIdDesc(factoryId));
    }

    @LocksFirst
    @Transactional
    public ShipmentView portalSubmitShipment(ShipmentReq req) {
        MfgOrder mo = orders.lockById(req.moId()).orElseThrow(() -> BizException.notFound("委托单"));
        Long factoryId = currentUser.portalPartnerId();
        if (mo.getMoType() != MoType.OEM || !factoryId.equals(mo.getFactoryId()) || !mo.visibleToFactory()) {
            throw BizException.notFound("委托单");
        }
        if (mo.getStatus() != MoStatus.ISSUED && mo.getStatus() != MoStatus.COMPLETED) {
            throw new BizException("委托单 " + mo.getMoNo() + " 当前为" + mo.getStatus().getLabel() + "，仅发料生产中或已完工的委托单可登记发运");
        }
        BigDecimal alreadyShipped = shipments.sumActiveShipQtyByMoId(mo.getId());
        BigDecimal newTotal = alreadyShipped.add(req.shipQty());
        BigDecimal maxAllowed = mo.getPlannedQty().multiply(new BigDecimal("1.20"));
        if (newTotal.compareTo(maxAllowed) > 0) {
            throw new BizException("委托单 " + mo.getMoNo() + " 累计发运数量（" + newTotal.stripTrailingZeros().toPlainString()
                    + "）超过计划数量 120% 上限（" + maxAllowed.stripTrailingZeros().toPlainString() + "）");
        }
        OemShipment s = new OemShipment();
        s.setShipNo(docNo.next("FY", time.today()));
        s.setMoId(mo.getId());
        s.setFactoryId(factoryId);
        s.setExtBatchNo(blankToNull(req.extBatchNo()));
        s.setShipQty(req.shipQty());
        s.setCartonCount(req.cartonCount());
        s.setPalletCount(req.palletCount());
        s.setCarrier(req.carrier().trim());
        s.setTrackingNo(req.trackingNo().trim());
        s.setVehicleNo(blankToNull(req.vehicleNo()));
        s.setShipDate(req.shipDate());
        s.setExpectedArrival(req.expectedArrival());
        s.setTempCondition(blankToNull(req.tempCondition()));
        s.setNote(blankToNull(req.note()));
        s.setStatus("IN_TRANSIT");
        s.setShippedBy(currentUser.usernameOrSystem());
        s.setShippedAt(time.now());
        shipments.save(s);
        audit.log("受托厂登记委外发运", s.getShipNo(), "委托单 " + mo.getMoNo() + "，数量 " + s.getShipQty() + "，" + s.getCarrier() + " " + s.getTrackingNo());
        return shipmentViews(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public ShipmentView receiveShipment(Long id, ReceiveReq req) {
        OemShipment s = shipments.lockById(id).orElseThrow(() -> BizException.notFound("委外发运通知单"));
        if (!"IN_TRANSIT".equals(s.getStatus())) {
            throw new BizException("发运单 " + s.getShipNo() + " 当前状态不能签收");
        }
        s.setStatus("RECEIVED");
        s.setReceivedBy(currentUser.usernameOrSystem());
        s.setReceivedAt(time.now());
        s.setReceiveNote(req == null ? null : blankToNull(req.note()));
        shipments.save(s);
        audit.log("品牌方签收委外发运", s.getShipNo(), "签收人 " + s.getReceivedBy(), s.getReceiveNote());
        return shipmentViews(List.of(s)).get(0);
    }

    // ---------- 3. 寄存仓余料退回 / 就地销毁申请 ----------

    /** 返回本厂寄存仓“可用余料”批次（已扣除在产委托单占用及待审批的余料申请）。 */
    @Transactional(readOnly = true)
    public List<ConsignBatchView> portalConsignBatches() {
        Long factoryId = currentUser.portalPartnerId();
        List<ConsignmentStock.Line> lines = consignment.ofFactory(factoryId);
        if (lines.isEmpty()) {
            return List.of();
        }
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        Map<Long, BigDecimal> pendingByBatch = disposalRequests.findByFactoryIdAndStatus(factoryId, "PENDING").stream()
                .collect(Collectors.groupingBy(OemDisposalRequest::getBatchId,
                        Collectors.reducing(BigDecimal.ZERO, OemDisposalRequest::getQty, BigDecimal::add)));
        return lines.stream().map(l -> {
            BigDecimal available = l.free().subtract(pendingByBatch.getOrDefault(l.batch().getId(), BigDecimal.ZERO));
            if (available.signum() <= 0) {
                return null;
            }
            Warehouse w = wm.get(l.warehouseId());
            return new ConsignBatchView(l.warehouseId(), w == null ? "" : w.getName(), l.batch().getId(), l.batch().getBatchNo(),
                    l.item().getCode(), l.item().getName(), l.item().getUnit(), available);
        }).filter(java.util.Objects::nonNull).toList();
    }

    @Transactional(readOnly = true)
    public List<DisposalRequestView> listDisposalRequests() {
        return disposalViews(disposalRequests.findTop200ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<DisposalRequestView> listAllDisposalRequests() {
        return disposalViews(disposalRequests.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<DisposalRequestView> pendingDisposalRequests() {
        return disposalViews(disposalRequests.findByStatusOrderByIdAsc("PENDING"));
    }

    @Transactional(readOnly = true)
    public List<DisposalRequestView> portalDisposalRequests() {
        Long factoryId = currentUser.portalPartnerId();
        return disposalViews(disposalRequests.findByFactoryIdOrderByIdDesc(factoryId));
    }

    @LocksFirst
    @Transactional
    public DisposalRequestView portalSubmitDisposalRequest(DisposalRequestReq req) {
        Batch b = batches.lockById(req.batchId()).orElseThrow(() -> BizException.notFound("批次"));
        Long factoryId = currentUser.portalPartnerId();
        String kind = req.kind().trim().toUpperCase();
        if (!"RETURN".equals(kind) && !"DESTROY".equals(kind)) {
            throw new BizException("申请类型只能是 RETURN（余料退回）或 DESTROY（就地销毁）");
        }
        Warehouse wh = warehouses.findFirstByKindAndPartnerIdOrderByIdAsc(WarehouseKind.OEM, factoryId)
                .orElseThrow(() -> new BizException("当前受托生产企业尚未配置寄存仓，无法提交余料处理申请"));
        String reqNo = docNo.next("YL", time.today());
        BigDecimal freeQty = consignment.ofFactory(factoryId).stream()
                .filter(l -> l.warehouseId().equals(wh.getId()) && l.batch().getId().equals(b.getId()))
                .map(ConsignmentStock.Line::free)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pendingQty = disposalRequests.findByFactoryIdAndStatus(factoryId, "PENDING").stream()
                .filter(x -> x.getBatchId().equals(b.getId()))
                .map(OemDisposalRequest::getQty)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal available = freeQty.subtract(pendingQty);
        if (available.compareTo(req.qty()) < 0) {
            throw new BizException("批次 " + b.getBatchNo() + " 在本厂寄存仓可申请余料仅 "
                    + (available.signum() > 0 ? available.stripTrailingZeros().toPlainString() : "0")
                    + "（已扣除在产委托单占用及待审批申请），不能超额提交");
        }
        OemDisposalRequest r = new OemDisposalRequest();
        r.setRequestNo(reqNo);
        r.setFactoryId(factoryId);
        r.setWarehouseId(wh.getId());
        r.setKind(kind);
        r.setBatchId(b.getId());
        r.setQty(req.qty());
        r.setReason(req.reason().trim());
        r.setMethodNote(blankToNull(req.methodNote()));
        r.setStatus("PENDING");
        r.setRequestedBy(currentUser.usernameOrSystem());
        r.setRequestedAt(time.now());
        disposalRequests.save(r);
        audit.log("受托厂发起余料处理申请", r.getRequestNo(), ("RETURN".equals(kind) ? "余料退回" : "就地销毁") + "，批次 " + b.getBatchNo() + "，数量 " + r.getQty(), r.getReason());
        return disposalViews(List.of(r)).get(0);
    }

    @LocksFirst
    @Transactional
    public DisposalRequestView reviewDisposalRequest(Long id, ReviewReq req) {
        OemDisposalRequest r = disposalRequests.lockById(id).orElseThrow(() -> BizException.notFound("余料处理申请"));
        if (!"PENDING".equals(r.getStatus())) {
            throw new BizException("申请 " + r.getRequestNo() + " 当前状态不能重复审批");
        }
        if (!req.approved() && (req.note() == null || req.note().isBlank())) {
            throw new BizException("驳回申请时请填写说明");
        }
        if (req.approved() && "RETURN".equals(r.getKind()) && req.toWarehouseId() != null) {
            oemDisposalService.returnToOwn(new OemDisposalService.ReturnReq(
                    r.getWarehouseId(), req.toWarehouseId(), time.today(),
                    "门户申请 " + r.getRequestNo() + "：" + r.getReason(),
                    List.of(new OemDisposalService.LineReq(r.getBatchId(), r.getQty()))));
        }
        r.setStatus(req.approved() ? "APPROVED" : "REJECTED");
        r.setReviewedBy(currentUser.usernameOrSystem());
        r.setReviewedAt(time.now());
        r.setReviewNote(blankToNull(req.note()));
        disposalRequests.save(r);
        audit.log(req.approved() ? "批准受托厂余料申请" : "驳回受托厂余料申请", r.getRequestNo(), "审批人 " + r.getReviewedBy(), r.getReviewNote());
        return disposalViews(List.of(r)).get(0);
    }

    // ---------- 4. 受托厂绩效周期快照与门户改进通报 ----------

    @Transactional(readOnly = true)
    public List<PerfSnapshotView> listPerfSnapshots() {
        return perfViews(perfSnapshots.findTop200ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<PerfSnapshotView> listAllPerfSnapshots() {
        return perfViews(perfSnapshots.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<PerfSnapshotView> portalPerfNotices() {
        Long factoryId = currentUser.portalPartnerId();
        return perfViews(perfSnapshots.findByFactoryIdAndPublishedToOemTrueOrderByIdDesc(factoryId));
    }

    @Transactional
    public PerfSnapshotView createPerfSnapshot(PerfSnapshotReq req) {
        Partner f = lookup.partner(req.factoryId());
        if (f.getKind() != PartnerKind.OEM) {
            throw new BizException(f.getName() + " 不是受托生产企业");
        }
        if (req.periodTo().isBefore(req.periodFrom())) {
            throw new BizException("考核周期结束日期不能早于开始日期");
        }
        FactoryPerformance.Row live = performance.report(req.periodFrom(), req.periodTo()).stream()
                .filter(r -> r.factoryId().equals(f.getId()))
                .findFirst().orElse(null);
        BigDecimal passRate = req.passRatePct() != null ? req.passRatePct()
                : (live != null && live.passRatePct() != null ? live.passRatePct() : new BigDecimal("100.0"));
        BigDecimal onTimeRate = req.onTimeRatePct() != null ? req.onTimeRatePct()
                : (live != null && live.onTimeRatePct() != null ? live.onTimeRatePct() : new BigDecimal("100.0"));
        BigDecimal overuseRate = req.overuseRatePct() != null ? req.overuseRatePct()
                : (live != null && live.overuseRatePct() != null ? live.overuseRatePct() : BigDecimal.ZERO);
        int score = req.score() != null ? req.score()
                : (live != null && live.score() != null ? live.score() : 100);
        String grade = req.grade() != null && !req.grade().isBlank() ? req.grade().trim().toUpperCase()
                : (live != null && live.grade() != null ? live.grade()
                : (score >= 90 ? "A" : score >= 80 ? "B" : score >= 70 ? "C" : "D"));
        OemPerfSnapshot s = new OemPerfSnapshot();
        s.setPeriodLabel(req.periodLabel().trim());
        s.setPeriodFrom(req.periodFrom());
        s.setPeriodTo(req.periodTo());
        s.setFactoryId(f.getId());
        s.setPassRatePct(passRate.setScale(1, RoundingMode.HALF_UP));
        s.setOnTimeRatePct(onTimeRate.setScale(1, RoundingMode.HALF_UP));
        s.setOveruseRatePct(overuseRate.setScale(1, RoundingMode.HALF_UP));
        s.setScore(score);
        s.setGrade(grade);
        s.setPublishedToOem(false);
        s.setImprovementNote(blankToNull(req.improvementNote()));
        s.setCreatedBy(currentUser.usernameOrSystem());
        s.setCreatedAt(time.now());
        perfSnapshots.save(s);
        audit.log("归档受托厂绩效快照", s.getPeriodLabel(), f.getName() + "，得分 " + s.getScore() + "（" + s.getGrade() + " 级）");
        return perfViews(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public PerfSnapshotView publishPerfSnapshot(Long id, PublishReq req) {
        OemPerfSnapshot s = perfSnapshots.lockById(id).orElseThrow(() -> BizException.notFound("绩效快照"));
        s.setPublishedToOem(true);
        if (req != null && req.improvementNote() != null && !req.improvementNote().isBlank()) {
            s.setImprovementNote(req.improvementNote().trim());
        }
        s.setPublishedBy(currentUser.usernameOrSystem());
        s.setPublishedAt(time.now());
        perfSnapshots.save(s);
        audit.log("发布受托厂绩效改进通报", s.getPeriodLabel(), lookup.partner(s.getFactoryId()).getName() + "，" + s.getGrade() + " 级", s.getImprovementNote());
        return perfViews(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public PerfSnapshotView portalAckPerfNotice(Long id, AckNoteReq req) {
        OemPerfSnapshot s = perfSnapshots.lockById(id).orElseThrow(() -> BizException.notFound("绩效改进通报"));
        Long factoryId = currentUser.portalPartnerId();
        if (!factoryId.equals(s.getFactoryId()) || !s.isPublishedToOem()) {
            throw BizException.notFound("绩效改进通报");
        }
        if (s.getOemAckedAt() != null) {
            throw new BizException("该绩效改进通报已确认，不能重复提交");
        }
        s.setOemAckNote(req.note().trim());
        s.setOemAckedBy(currentUser.usernameOrSystem());
        s.setOemAckedAt(time.now());
        perfSnapshots.save(s);
        audit.log("受托厂确认绩效改进通报", s.getPeriodLabel(), lookup.partner(factoryId).getName(), s.getOemAckNote());
        return perfViews(List.of(s)).get(0);
    }

    // ---------- 视图拼装 ----------

    private List<FirstArticleView> firstArticleViews(List<OemFirstArticle> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, MfgOrder> moMap = new HashMap<>();
        orders.findAllById(list.stream().map(OemFirstArticle::getMoId).distinct().toList()).forEach(m -> moMap.put(m.getId(), m));
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Item> im = lookup.itemMap();
        return list.stream().map(fa -> {
            MfgOrder mo = moMap.get(fa.getMoId());
            Partner f = pm.get(fa.getFactoryId());
            Item fg = mo == null ? null : im.get(mo.getFgItemId());
            String stLabel = switch (fa.getStatus()) {
                case "APPROVED" -> "已放行";
                case "REJECTED" -> "已驳回";
                default -> "待审核";
            };
            return new FirstArticleView(fa.getId(), fa.getCheckNo(), fa.getMoId(), mo == null ? "" : mo.getMoNo(),
                    fa.getFactoryId(), f == null ? "" : f.getName(), fg == null ? "" : fg.getCode(), fg == null ? "" : fg.getName(),
                    fa.getSampleQty(), fa.isPackagingOk(), fa.isCodingOk(), fa.isNetContentOk(), fa.isSealingOk(), fa.isAppearanceOk(),
                    fa.getNote(), fa.getStatus(), stLabel, fa.getSubmittedBy(), fa.getSubmittedAt(),
                    fa.getReviewedBy(), fa.getReviewedAt(), fa.getReviewNote());
        }).toList();
    }

    private List<ShipmentView> shipmentViews(List<OemShipment> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, MfgOrder> moMap = new HashMap<>();
        orders.findAllById(list.stream().map(OemShipment::getMoId).distinct().toList()).forEach(m -> moMap.put(m.getId(), m));
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Item> im = lookup.itemMap();
        return list.stream().map(s -> {
            MfgOrder mo = moMap.get(s.getMoId());
            Partner f = pm.get(s.getFactoryId());
            Item fg = mo == null ? null : im.get(mo.getFgItemId());
            String stLabel = switch (s.getStatus()) {
                case "RECEIVED" -> "已签收";
                case "CANCELLED" -> "已取消";
                default -> "在途待收";
            };
            return new ShipmentView(s.getId(), s.getShipNo(), s.getMoId(), mo == null ? "" : mo.getMoNo(),
                    s.getFactoryId(), f == null ? "" : f.getName(), fg == null ? "" : fg.getCode(), fg == null ? "" : fg.getName(),
                    s.getExtBatchNo(), s.getShipQty(), s.getCartonCount(), s.getPalletCount(),
                    s.getCarrier(), s.getTrackingNo(), s.getVehicleNo(), s.getShipDate(), s.getExpectedArrival(),
                    s.getTempCondition(), s.getNote(), s.getStatus(), stLabel,
                    s.getShippedBy(), s.getShippedAt(), s.getReceivedBy(), s.getReceivedAt(), s.getReceiveNote());
        }).toList();
    }

    private List<DisposalRequestView> disposalViews(List<OemDisposalRequest> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Warehouse> wm = warehouses.findAllById(list.stream().map(OemDisposalRequest::getWarehouseId).distinct().toList()).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity()));
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(OemDisposalRequest::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        return list.stream().map(r -> {
            Partner f = pm.get(r.getFactoryId());
            Warehouse w = wm.get(r.getWarehouseId());
            Batch b = bm.get(r.getBatchId());
            Item i = b == null ? null : im.get(b.getItemId());
            String stLabel = switch (r.getStatus()) {
                case "APPROVED" -> "已批准";
                case "REJECTED" -> "已驳回";
                default -> "待审批";
            };
            return new DisposalRequestView(r.getId(), r.getRequestNo(), r.getFactoryId(), f == null ? "" : f.getName(),
                    r.getWarehouseId(), w == null ? "" : w.getName(), r.getKind(), "RETURN".equals(r.getKind()) ? "余料退回" : "就地销毁",
                    r.getBatchId(), b == null ? "" : b.getBatchNo(), i == null ? "" : i.getCode(), i == null ? "" : i.getName(),
                    i == null ? "" : i.getUnit(), r.getQty(), r.getReason(), r.getMethodNote(), r.getStatus(), stLabel,
                    r.getRequestedBy(), r.getRequestedAt(), r.getReviewedBy(), r.getReviewedAt(), r.getReviewNote());
        }).toList();
    }

    private List<PerfSnapshotView> perfViews(List<OemPerfSnapshot> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(s -> {
            Partner f = pm.get(s.getFactoryId());
            return new PerfSnapshotView(s.getId(), s.getPeriodLabel(), s.getPeriodFrom(), s.getPeriodTo(),
                    s.getFactoryId(), f == null ? "" : f.getName(), s.getPassRatePct(), s.getOnTimeRatePct(), s.getOveruseRatePct(),
                    s.getScore(), s.getGrade(), s.isPublishedToOem(), s.getImprovementNote(), s.getPublishedBy(), s.getPublishedAt(),
                    s.getOemAckNote(), s.getOemAckedBy(), s.getOemAckedAt(), s.getCreatedBy(), s.getCreatedAt());
        }).toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
