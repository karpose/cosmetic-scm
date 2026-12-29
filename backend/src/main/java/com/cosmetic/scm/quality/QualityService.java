package com.cosmetic.scm.quality;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.domain.rules.KeyMaterialRule;
import com.cosmetic.scm.domain.rules.LabelMakerRule;
import com.cosmetic.scm.domain.rules.OemQsoRule;
import com.cosmetic.scm.oemqso.OemQsoRepository;
import com.cosmetic.scm.oemqso.OemQsoTerms;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.QcStage;
import com.cosmetic.scm.domain.RetainStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.inventory.InventoryService.BatchView;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.plm.ProductFilingRepository;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.RetainSample;
import com.cosmetic.scm.qms.RetainSampleRepository;
import com.cosmetic.scm.security.AppUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 质量放行。物料检验放行后才能发料；成品在受托厂出厂放行的基础上，
 * 还须由品牌方质量安全负责人上市放行（GMP 第四十五、五十五条）。
 * 每次签批都需要签批人再次输入密码，签批人、时间、结论、理由全部留痕。
 */
@Service
@RequiredArgsConstructor
public class QualityService {

    private final com.cosmetic.scm.common.PlmPolicies policies;
    private final com.cosmetic.scm.common.QmsPolicies qmsPolicies;
    private final com.cosmetic.scm.oemportal.OemReportRepository oemReports;
    @org.springframework.beans.factory.annotation.Value("${scm.oem.require-qso-review-for-release:false}")
    private boolean requireQsoReview;
    private final com.cosmetic.scm.master.PartnerRepository partners;
    private final OemQsoRepository oemQsos;
    private final com.cosmetic.scm.oemqso.OemQsoOfflineRepository oemQsoOfflines;

    @org.springframework.beans.factory.annotation.Value("${scm.compliance.require-docs-for-release:false}")
    private boolean requireComplianceDocs;

    private final com.cosmetic.scm.plm.ComplianceService compliance;
    private final QualitySpecService specs;
    private final FactoryTests factoryTests;
    private final com.cosmetic.scm.plm.ArtworkProofService artworkProofs;
    private final com.cosmetic.scm.plm.LabelChecks labelChecks;
    @org.springframework.beans.factory.annotation.Value("${scm.label.require-check-for-release:false}")
    private boolean requireLabelCheck;
    private final com.cosmetic.scm.master.MasterService master;
    private final com.cosmetic.scm.master.RegulatoryService regulatory;
    private final com.cosmetic.scm.approvedlist.ApprovedSources approvedSources;
    private final com.cosmetic.scm.purchase.ReceiptChecks receiptChecks;
    private final com.cosmetic.scm.keymaterial.KeyMaterials keyMaterials;

    private final QualityDecisionRepository decisions;
    private final com.cosmetic.scm.inventory.GenealogyRepository genealogy;
    private final com.cosmetic.scm.recall.RecallRepository recalls;
    private final BatchRepository batches;
    private final InventoryService inventory;
    private final StockRepository stocks;
    private final MfgOrderRepository mfgOrders;
    private final DeviationRepository deviations;
    private final com.cosmetic.scm.supplierreturn.SupplierReturnRepository supplierReturns;
    private final RetainSampleRepository retainSamples;
    private final com.cosmetic.scm.qms.RetainSiteRepository retainSites;
    private final ProductFilingRepository filings;
    private final com.cosmetic.scm.plm.FilingFactoryRepository filingFactories;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final com.cosmetic.scm.oemsupervision.OemChangeRepository oemChanges;
    private final com.cosmetic.scm.attachment.AttachmentRepository attachments;
    private final ReleaseFileRepository releaseFiles;
    private final com.cosmetic.scm.mes.BatchRecordStepRepository recordSteps;
    @org.springframework.beans.factory.annotation.Value("${scm.oem.require-report-file-for-release:true}")
    private boolean requireReportFile;

    /** artworkConfirmed：包材有已批准的设计稿时，确认印刷内容与它一致。receiptNote：来料验收有不符仍放行的，写明怎么处理的。 */
    public record MaterialDecisionReq(@NotNull Decision decision,
                                      @NotBlank(message = "请填写检验报告编号") @Size(max = 60) String reportNo,
                                      @NotBlank(message = "请填写签批说明") @Size(max = 500) String note,
                                      @NotBlank(message = "请输入签批密码") String password, boolean artworkConfirmed,
                                      @Size(max = 300, message = "验收不符的处理说明最多 300 字") String receiptNote) {
        public MaterialDecisionReq(Decision decision, String reportNo, String note, String password) {
            this(decision, reportNo, note, password, false, null);
        }
    }

    public record ReleaseReq(@NotNull Decision decision,
                             @Size(max = 60) String reportNo,
                             @NotBlank(message = "请填写签批说明") @Size(max = 500) String note,
                             boolean oemReleaseReviewed,
                             boolean inspectionPassed,
                             boolean recordsComplete,
                             boolean consistentWithFiling,
                             @Min(0) Integer retainQty,
                             @Size(max = 100) String retainLocation,
                             @NotBlank(message = "请输入签批密码") String password,
                             Long retainSiteId, Long retainWarehouseId, @Size(max = 300) String labelNote,
                             @Size(max = 20, message = "出厂检验报告最多选 20 个文件") List<Long> reportFileIds,
                             @Size(max = 300) String batchRecordNote) {

        public ReleaseReq(Decision decision, String reportNo, String note, boolean oemReleaseReviewed, boolean inspectionPassed, boolean recordsComplete,
                          boolean consistentWithFiling, Integer retainQty, String retainLocation, String password, Long retainSiteId, Long retainWarehouseId,
                          String labelNote, List<Long> reportFileIds) {
            this(decision, reportNo, note, oemReleaseReviewed, inspectionPassed, recordsComplete, consistentWithFiling, retainQty, retainLocation, password,
                    retainSiteId, retainWarehouseId, labelNote, reportFileIds, null);
        }

        /** 不选留样地点：只登记了一个在用地点时用它，没有登记地点时留空。 */
        public ReleaseReq(Decision decision, String reportNo, String note, boolean oemReleaseReviewed, boolean inspectionPassed,
                          boolean recordsComplete, boolean consistentWithFiling, Integer retainQty, String retainLocation, String password) {
            this(decision, reportNo, note, oemReleaseReviewed, inspectionPassed, recordsComplete, consistentWithFiling, retainQty, retainLocation, password, null, null, null, null);
        }
    }

    public record FreezeReq(@NotEmpty List<String> batchNos,
                            @NotBlank(message = "请填写冻结原因") @Size(max = 300) String reason,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record UnfreezeReq(@NotBlank(message = "请填写解冻原因") @Size(max = 300) String reason,
                              @NotBlank(message = "请输入签批密码") String password) {
    }

    public record DecisionView(Long id, Long batchId, String batchNo, String itemName, QcStage stage, String stageLabel,
                               Decision decision, String decisionLabel, String reportNo, String note, String checklist,
                               Integer retainQty, Long retainWarehouseId, String retainLocation, LocalDate retainUntil,
                               String signedByName, LocalDateTime signedAt, String factoryNote, List<String> reportFiles) {
    }

    /** 放行弹窗里可以选作出厂检验报告的文件。source：传到成品批次还是委托单上的。 */
    public record ReportFile(Long id, String fileName, String source, String note, String uploadedBy, LocalDateTime uploadedAt) {
    }

    /** required：委托生产的批次不选文件不能放行。 */
    public record ReportFiles(boolean oem, boolean required, List<ReportFile> files) {
    }

    public record QueueView(List<BatchView> quarantine, List<BatchView> pendingRelease, List<BatchView> frozen,
                            List<BatchView> outdated,
                            List<DecisionView> recent) {
    }

    public record QualitySummary(long quarantineCount, long pendingReleaseCount, long frozenCount,
                                 long decisions30dTotal, long material30dReleased, long material30dRejected,
                                 Double material30dPassRatePct, long market30dReleased, long market30dRejected,
                                 Double market30dPassRatePct) {
    }

    public record NcrDispositionRow(Long batchId, String batchNo, String itemCode, String itemName, String itemType,
                                    String unit, BatchStatus batchStatus, String batchStatusLabel,
                                    SourceType sourceType, String sourceNo, String partnerName,
                                    java.math.BigDecimal qtyIn, java.math.BigDecimal onHand,
                                    String reason, java.math.BigDecimal returnedQty,
                                    List<String> supplierReturnNos, int openDeviationCount, List<String> deviationNos,
                                    String closureState, String closureStateLabel, String recommendedAction,
                                    List<String> reworkNos, boolean outsourced) {
    }

    @Transactional(readOnly = true)
    public QueueView queue() {
        return new QueueView(
                inventory.toViews(batches.findByStatusInOrderByIdDesc(List.of(BatchStatus.QUARANTINE))),
                inventory.toViews(batches.findByStatusInOrderByIdDesc(List.of(BatchStatus.PENDING_RELEASE))),
                inventory.toViews(batches.findByStatusInOrderByIdDesc(List.of(BatchStatus.FROZEN))),
                inventory.toViews(batches.findExpiredMaterialsInStock(BatchStatus.RELEASED, time.today())),
                toViews(decisions.findTop50ByOrderByIdDesc()));
    }

    @Transactional(readOnly = true)
    public List<DecisionView> listAllDecisions() {
        return toViews(decisions.findAllByOrderByIdDesc());
    }

    /** 不合格品与冻结批次处置闭环台账：关联在库结存、退供单与质量偏差，识别待处置风险。 */
    @Transactional(readOnly = true)
    public List<NcrDispositionRow> ncrDispositions() {
        List<Batch> list = batches.findByStatusInOrderByIdDesc(List.of(BatchStatus.REJECTED, BatchStatus.FROZEN));
        if (list.isEmpty()) {
            return List.of();
        }
        List<BatchView> views = inventory.toViews(list);
        List<Long> batchIds = list.stream().map(Batch::getId).toList();
        Map<Long, List<Deviation>> devByBatch = deviations.findByBatchIdIn(batchIds).stream()
                .collect(Collectors.groupingBy(Deviation::getBatchId));
        Map<Long, List<com.cosmetic.scm.supplierreturn.SupplierReturn>> retByBatch = supplierReturns
                .findByBatchIdInOrderByIdDesc(batchIds).stream()
                .filter(r -> r.getStatus() != com.cosmetic.scm.domain.SupplierReturnStatus.CANCELLED)
                .collect(Collectors.groupingBy(com.cosmetic.scm.supplierreturn.SupplierReturn::getBatchId));
        // 没写冻结原因的，取最近一次判不合格的说明；一次查完，不逐批查库
        Map<Long, String> rejectNotes = new java.util.HashMap<>();
        decisions.findByBatchIdIn(batchIds).stream()
                .filter(d -> d.getDecision() == Decision.REJECTED)
                .sorted(java.util.Comparator.comparing(QualityDecision::getId).reversed())
                .forEach(d -> {
                    if (!rejectNotes.containsKey(d.getBatchId())) {
                        rejectNotes.put(d.getBatchId(), d.getNote());
                    }
                });
        Map<Long, List<com.cosmetic.scm.production.MfgOrder>> reworks = mfgOrders.findByReworkOfBatchIdInAndStatusInOrderById(batchIds,
                List.of(com.cosmetic.scm.domain.MoStatus.PLANNED, com.cosmetic.scm.domain.MoStatus.ISSUED, com.cosmetic.scm.domain.MoStatus.COMPLETED)).stream()
                .collect(Collectors.groupingBy(com.cosmetic.scm.production.MfgOrder::getReworkOfBatchId));
        java.util.Set<String> outsourcedNos = mfgOrders.findByMoNoIn(views.stream().filter(v -> v.sourceType() == SourceType.MO).map(BatchView::sourceNo).distinct().toList()).stream()
                .filter(m -> m.getMoType() == com.cosmetic.scm.domain.MoType.OEM).map(com.cosmetic.scm.production.MfgOrder::getMoNo).collect(Collectors.toSet());
        List<NcrDispositionRow> rows = new ArrayList<>();
        for (BatchView v : views) {
            List<Deviation> devs = devByBatch.getOrDefault(v.id(), List.of());
            int openDevs = (int) devs.stream().filter(d -> d.getStatus() == CaseStatus.OPEN).count();
            List<String> devNos = devs.stream().map(Deviation::getDeviationNo).toList();
            List<com.cosmetic.scm.supplierreturn.SupplierReturn> rets = retByBatch.getOrDefault(v.id(), List.of());
            java.math.BigDecimal retQty = rets.stream().map(com.cosmetic.scm.supplierreturn.SupplierReturn::getQty)
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
            List<String> retNos = rets.stream().map(com.cosmetic.scm.supplierreturn.SupplierReturn::getReturnNo).toList();
            String reason = v.freezeReason();
            if (reason == null || reason.isBlank()) {
                reason = rejectNotes.get(v.id());
            }
            boolean hasStock = v.onHand() != null && v.onHand().signum() > 0;
            List<String> reworkNos = reworks.getOrDefault(v.id(), List.of()).stream().map(com.cosmetic.scm.production.MfgOrder::getMoNo).toList();
            boolean outsourced = v.sourceType() == SourceType.MO && outsourcedNos.contains(v.sourceNo());
            // 委托生产的不合格成品可以退回受托厂或下返工单
            String finish = v.sourceType() == SourceType.PO ? "退供或报废清零" : outsourced && ItemType.SF.name().equals(v.itemType()) ? "退回受托厂或报废清零"
                    : outsourced ? "退回受托厂、返工或报废清零" : "报废清零";
            String state;
            String stateLabel;
            String action;
            if (!hasStock && openDevs == 0) {
                state = "CLOSED";
                stateLabel = "已清零闭环";
                action = "已闭环";
            } else if (!hasStock) {
                state = "IN_PROGRESS";
                stateLabel = "待关偏差";
                action = "跟进关闭关联质量偏差";
            } else if (openDevs > 0 || !retNos.isEmpty() || !reworkNos.isEmpty()) {
                state = "IN_PROGRESS";
                stateLabel = "处置中";
                action = v.status() == BatchStatus.FROZEN ? "调查后解冻或判不合格" : (v.sourceType() == SourceType.PO ? "跟进退供或报废清零" : "跟进偏差，并" + finish);
            } else {
                state = "PENDING";
                stateLabel = "待处置";
                action = v.status() == BatchStatus.FROZEN ? "核查冻结原因并登记偏差" : (v.sourceType() == SourceType.PO ? "发起退供或报废清零" : "登记偏差，评估后" + finish);
            }
            rows.add(new NcrDispositionRow(v.id(), v.batchNo(), v.itemCode(), v.itemName(), v.itemType(),
                    v.unit(), v.status(), v.statusLabel(), v.sourceType(), v.sourceNo(), v.partnerName(),
                    v.qtyIn(), v.onHand(), reason, retQty, retNos, openDevs, devNos, state, stateLabel, action, reworkNos, outsourced));
        }
        return rows;
    }

    @Transactional(readOnly = true)
    public QualitySummary summary() {
        long qCount = batches.countByStatus(BatchStatus.QUARANTINE);
        long prCount = batches.countByStatus(BatchStatus.PENDING_RELEASE);
        long frCount = batches.countByStatus(BatchStatus.FROZEN);
        List<QualityDecision> recent30 = decisions.findBySignedAtGreaterThanEqual(time.now().minusDays(30));
        long matRel = recent30.stream().filter(d -> d.getStage() == QcStage.MATERIAL_QC && d.getDecision() == Decision.RELEASED).count();
        long matRej = recent30.stream().filter(d -> d.getStage() == QcStage.MATERIAL_QC && d.getDecision() == Decision.REJECTED).count();
        long mktRel = recent30.stream().filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.RELEASED).count();
        long mktRej = recent30.stream().filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.REJECTED).count();
        Double matRate = (matRel + matRej) == 0 ? null : Math.round(matRel * 1000.0 / (matRel + matRej)) / 10.0;
        Double mktRate = (mktRel + mktRej) == 0 ? null : Math.round(mktRel * 1000.0 / (mktRel + mktRej)) / 10.0;
        return new QualitySummary(qCount, prCount, frCount, recent30.size(), matRel, matRej, matRate, mktRel, mktRej, mktRate);
    }

    @Transactional(readOnly = true)
    public List<DecisionView> decisionsOf(Long batchId) {
        return toViews(decisions.findByBatchIdOrderByIdDesc(batchId));
    }

    /** 物料（原料、包材）检验放行或拒收。放行后发现问题冻结的，调查后可以直接判不合格，不用先解冻。 */
    @Transactional
    public BatchView materialDecision(Long batchId, MaterialDecisionReq req, AppUser signer) {
        Batch b = lockBatch(batchId);
        Item item = lookup.item(b.getItemId());
        if (item.getItemType() == ItemType.FG) {
            throw new BizException("成品批次请走上市放行");
        }
        boolean frozen = b.getStatus() == BatchStatus.FROZEN;
        if (frozen && req.decision() == Decision.RELEASED) {
            throw new BizException("批次 " + b.getBatchNo() + " 已冻结，要继续使用请由质量安全负责人解冻");
        }
        // 超过使用期限的物料、没来得及灌装的料体按不合格品处理（GMP 第三十二条、第四十四条第二款），已放行的可以直接判
        boolean outdated = b.getStatus() == BatchStatus.RELEASED && req.decision() == Decision.REJECTED && ShelfLife.isExpired(b.getExpDate(), time.today());
        if (!frozen && !outdated && b.getStatus() != BatchStatus.QUARANTINE) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，不是待检状态");
        }
        if (req.decision() == Decision.RELEASED && regulatory.isBanned(item)) {
            throw new BizException(item.getName() + " 是禁用原料，不能放行。请判不合格后退回供应商或报废");
        }
        if (req.decision() == Decision.RELEASED && ShelfLife.isExpired(b.getExpDate(), time.today())) {
            throw new BizException("批次 " + b.getBatchNo() + " 已过有效期，不能放行");
        }
        String artworkCheck = null;
        SourceCheck source = null;
        ReceiptCheckRule.Status receipt = null;
        KeyMaterialRule.State sample = null;
        if (req.decision() == Decision.RELEASED) {
            source = checkSource(b, item);
            receipt = checkReceipt(b, req.receiptNote());
            sample = checkSample(b, item);
            specs.blocker(b).ifPresent(m -> {
                throw new BizException(m);
            });
            requireNoOpenDeviation(b);
            if (item.getItemType() == ItemType.SF) {
                requireMaterialsUsable(b);
            }
            var printCheck = artworkProofs.checkForRelease(b, item, req.artworkConfirmed());
            if (printCheck != null) {
                artworkCheck = printCheck.text();
                b.setArtworkId(printCheck.artworkId());
                b.setProofId(printCheck.proofId());
            }
        }
        b.setStatus(req.decision() == Decision.RELEASED ? BatchStatus.RELEASED : BatchStatus.REJECTED);
        batches.save(b);
        QualityDecision d = newDecision(b, QcStage.MATERIAL_QC, req.decision(), req.reportNo(), req.note(), signer);
        d.setChecklist(artworkCheck);
        d.setSourceStatus(source == null ? null : source.state().name());
        d.setSampleStatus(sample == null ? null : sample.name());
        d.setReceiptStatus(receipt == null ? null : receipt.name());
        d.setReceiptNote(receipt == ReceiptCheckRule.Status.ISSUE ? req.receiptNote().trim() : null);
        decisions.save(d);
        audit.log(req.decision() == Decision.RELEASED ? "物料检验放行" : frozen ? "冻结物料判不合格" : outdated ? "过期物料判不合格" : "物料检验拒收", b.getBatchNo(),
                item.getName() + "，报告 " + req.reportNo().trim() + (artworkCheck == null ? "" : "，" + artworkCheck)
                        + (source == null || source.text() == null ? "" : "。放行时提醒：" + source.text())
                        + (receipt == ReceiptCheckRule.Status.MISSING ? "。没有来料验收记录" : "")
                        + (sample == KeyMaterialRule.State.MISSING ? "。关键原料没有留样" : "")
                        + (d.getReceiptNote() == null ? "" : "。来料验收有不符，处理说明：" + d.getReceiptNote()), req.note().trim());
        return single(b);
    }

    /** 关键原料要留样（默认只提醒，看采购规则）。 */
    private KeyMaterialRule.State checkSample(Batch b, Item item) {
        KeyMaterialRule.State s = keyMaterials.status(b);
        if (s == KeyMaterialRule.State.MISSING && keyMaterials.required()) {
            throw new BizException(item.getName() + " 是关键原料，批次 " + b.getBatchNo() + " 还没有留样，不能放行。请先登记留样");
        }
        return s;
    }

    /** 采购来的物料要有验收记录（默认只提醒，看采购规则）；验收有不符的，放行要写怎么处理的，没有开关。 */
    private ReceiptCheckRule.Status checkReceipt(Batch b, String note) {
        ReceiptCheckRule.Status s = receiptChecks.status(b);
        if (s == ReceiptCheckRule.Status.MISSING && receiptChecks.required()) {
            throw new BizException("批次 " + b.getBatchNo() + " 没有来料验收记录，不能放行。请先在“采购入库 → 来料验收”补登");
        }
        if (s == ReceiptCheckRule.Status.ISSUE && (note == null || note.isBlank())) {
            throw new BizException("批次 " + b.getBatchNo() + " 来料验收有不符，放行要写明怎么处理的；不能用的请判不合格后退回供应商");
        }
        return s;
    }

    private record SourceCheck(com.cosmetic.scm.domain.rules.ApprovedSourceRule.State state, String text) {
    }

    /** 采购来的物料核对合格物料供应商名录；采购规则设成必须在名录内的，对不上不能放行。期初批次不核对。 */
    private SourceCheck checkSource(Batch b, Item item) {
        if (b.getSourceType() != SourceType.PO || b.getPartnerId() == null) {
            return null;
        }
        var checker = approvedSources.ofSuppliers(List.of(b.getPartnerId()));
        var state = checker.batch(b.getPartnerId(), item.getId(), b.getMakerName());
        String text = checker.text(state, lookup.partner(b.getPartnerId()).getName(), item.getName(), b.getPartnerId(), item.getId(), b.getMakerName());
        if (com.cosmetic.scm.domain.rules.ApprovedSourceRule.blocksRelease(state, approvedSources.required())) {
            throw new BizException(text + "，不能放行。请先核对包装上的生产企业并登记、签批合格名录，或判不合格后退回供应商");
        }
        return new SourceCheck(state, text);
    }

    /** 成品上市放行或不予放行。 */
    @Transactional
    public BatchView marketRelease(Long batchId, ReleaseReq req, AppUser signer) {
        Batch b = lockBatch(batchId);
        if (b.getStatus() == BatchStatus.PENDING_RELEASE && b.getSourceType() == SourceType.MO && b.getPartnerId() != null) {
            // 两把锁都在普通查询之前，避免读取换任前的快照。
            partners.lockById(b.getPartnerId()).orElseThrow(() -> BizException.notFound("生产方"));
        }
        Item item = lookup.item(b.getItemId());
        if (item.getItemType() != ItemType.FG) {
            throw new BizException("只有成品批次需要上市放行");
        }
        // 放行后（或放行前）发现问题冻结的，调查清楚可以直接判不合格，不用先解冻
        boolean frozen = b.getStatus() == BatchStatus.FROZEN;
        if (frozen && req.decision() == Decision.RELEASED) {
            throw new BizException("批次 " + b.getBatchNo() + " 已冻结，要继续使用请由质量安全负责人解冻");
        }
        if (!frozen && b.getStatus() != BatchStatus.PENDING_RELEASE) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，不是待上市放行状态");
        }
        var review = OemQsoTerms.forBatches(List.of(b), mfgOrders, oemReports, oemQsos, oemQsoOfflines).get(b.getId());
        boolean oem = review != null;
        if (oem && (requireQsoReview || qmsPolicies.enabled("OEM_REQUIRE_QSO_REVIEW")) && req.decision() == Decision.RELEASED && review.status() != OemQsoRule.Status.OK) {
            String advice = switch (review.status()) {
                case NOT_DECLARED -> "请质量部门核对受托厂负责人的纸质审核记录，在放行弹窗“登记线下审核”后再放行";
                case NO_QSO -> "请在主数据的往来单位按任命文件登记审核当日在任的负责人";
                default -> "请对照申报和任命文件核实审核人，登记有误时在往来单位作废后重新登记";
            };
            throw new BizException(review.description() + "，不能上市放行。" + advice);
        }

        QualityDecision d = newDecision(b, QcStage.MARKET_RELEASE, req.decision(), req.reportNo(), req.note(), signer);
        // 记下放行当时的核对结果：之后作废或补登任职记录，不改变已放行批次的结论（自查第 13 项按它核对）
        d.setOemQsoStatus(oem ? review.status().name() : null);
        var label = req.decision() == Decision.RELEASED ? labelChecks.forBatches(List.of(b)).get(b.getId()) : null;
        if (label != null) {
            requireLabel(label, req.labelNote());
            d.setLabelStatus(label.status().name());
            d.setLabelNote(label.status() == LabelMakerRule.Status.OK || req.labelNote() == null || req.labelNote().isBlank() ? null : req.labelNote().trim());
        }
        FactoryTests.Check factory = null;
        if (req.decision() == Decision.RELEASED) {
            // 只提醒不拦：记下放行当时的结果，之后修订标准不改变已放行批次的结论（自查第 13 项按它核对）
            factory = factoryTests.forBatches(List.of(b)).get(b.getId());
            d.setFactoryTestStatus(factory.status().name());
        }
        // 出厂检验报告文件（检查要点第 13 项）：记下质量安全负责人看的是哪几份，附件只增不删
        List<com.cosmetic.scm.attachment.Attachment> files = req.decision() == Decision.RELEASED ? chosenReports(b, req.reportFileIds()) : List.of();
        if (oem && req.decision() == Decision.RELEASED) {
            d.setReportFileCount(files.size());
        }
        // 生产方现在的问题只提醒不拦：货已经做出来了，由质量安全负责人判断，结果留在放行记录里
        List<String> factoryProblems = req.decision() == Decision.RELEASED ? factoryProblems(b) : List.of();
        if (!factoryProblems.isEmpty()) {
            String text = String.join("；", factoryProblems);
            d.setFactoryNote(text.length() > 300 ? text.substring(0, 300) : text);
        }
        BatchRecordCheck record = req.decision() == Decision.RELEASED ? batchRecord(b) : null;
        Warehouse retainWarehouse = null;
        String filingNote = "";
        com.cosmetic.scm.qms.RetainSite site = null;
        if (req.decision() == Decision.RELEASED) {
            List<String> missing = new ArrayList<>();
            if (oem && !(req.oemReleaseReviewed() && b.isOemReleased())) {
                missing.add("受托厂出厂放行记录已审核");
            }
            // 合规资料缺失默认只提醒，开关打开后才拦：一上线就拦的话，所有现存产品都放不了行
            if ((requireComplianceDocs || policies.enabled("COMPLIANCE_REQUIRE_DOCS"))) {
                Long versionId = b.getSourceType() == SourceType.MO ? mfgOrders.findByMoNo(b.getSourceNo()).map(com.cosmetic.scm.production.MfgOrder::getFormulaVersionId).orElse(null) : null;
                if (versionId == null) {
                    versionId = master.effectiveVersionId(item.getId());
                }
                compliance.missingFor(item.getId(), versionId).forEach(t -> missing.add("该配方版本的" + t + "已签批"));
            }
            if (!req.inspectionPassed()) {
                missing.add("出厂检验合格");
            }
            specs.blocker(b).ifPresent(missing::add);
            if (!req.recordsComplete()) {
                missing.add("批生产记录完整、物料平衡在限度内");
            }
            if (!req.consistentWithFiling()) {
                missing.add("配方、工艺、标签与注册备案资料一致");
            }
            if (!missing.isEmpty()) {
                throw new BizException("放行检查未完成：" + String.join("；", missing));
            }
            if (item.getFilingNo() == null || item.getFilingNo().isBlank()) {
                throw new BizException(item.getName() + " 还没有登记备案或注册编号，不能上市放行");
            }
            // 自产的以系统里的批记录为准；升级前发料、当时没有工艺路线的，写明纸质记录在哪里才能放
            if (record != null && !record.hasRecord()) {
                if (req.batchRecordNote() == null || req.batchRecordNote().isBlank()) {
                    throw new BizException(record.moNo() + " 在系统里没有批生产记录，请核对纸质批生产记录，写明存放位置和审核人后再放行");
                }
                d.setBatchRecordNote(req.batchRecordNote().trim());
            }
            requireNoOpenDeviation(b);
            requireReworkCauseClosed(b);
            requireMaterialsUsable(b);
            // 分段委托的：料体批次后来发现的重大偏差没关，成品也不能放行
            List<Batch> bulks = bulkBatches(b);
            bulks.forEach(this::requireNoOpenDeviation);
            // 只看现行的那条：注册证续期后，旧证的到期日不再有效
            var filed = filings.findByFgItemIdInAndStatusIn(List.of(item.productItemId()), List.of(FilingStatus.FILED, FilingStatus.CANCELLED));
            if (!filed.isEmpty() && filed.stream().allMatch(f -> f.getStatus() == FilingStatus.CANCELLED)) {
                throw new BizException(item.getName() + " 的注册备案已经注销，不能上市放行");
            }
            com.cosmetic.scm.plm.ProductRegistrations.current(filed)
                    .filter(f -> f.getExpiryDate() != null && f.getExpiryDate().isBefore(time.today()))
                    .ifPresent(f -> {
                        throw new BizException(item.getName() + " 的注册证 " + f.getFilingNo() + " 已于 " + f.getExpiryDate() + " 到期，不能上市放行");
                    });
            if (b.getSourceType() == SourceType.MO && b.getPartnerId() != null) {
                filingNote = com.cosmetic.scm.plm.FilingFactories.requireReleasable(filings, filingFactories, item, lookup.partner(b.getPartnerId()), b);
            }
            // 配制料体的那家同样要在注册备案填报的生产企业里，按料体的配制日期核对
            for (Batch bulk : bulks) {
                if (bulk.getSourceType() == SourceType.MO && bulk.getPartnerId() != null) {
                    String note = com.cosmetic.scm.plm.FilingFactories.requireReleasable(filings, filingFactories, item, lookup.partner(bulk.getPartnerId()), bulk);
                    filingNote = filingNote.isEmpty() ? note : filingNote;
                }
            }
            if (req.reportNo() == null || req.reportNo().isBlank()) {
                throw new BizException("请填写出厂检验报告编号");
            }
            if (oem && (requireReportFile && qmsPolicies.enabled("OEM_REQUIRE_REPORT_FILE", true)) && files.isEmpty()) {
                throw new BizException("委托生产的批次要先看出厂检验报告文件才能上市放行。请在放行弹窗里选受托厂上传的报告，还没有的先上传扫描件");
            }
            if (req.retainQty() == null || req.retainQty() <= 0 || req.retainLocation() == null || req.retainLocation().isBlank()) {
                throw new BizException("请登记留样数量和留样地点（每批出厂产品均应留样）");
            }
            if (ShelfLife.isExpired(b.getExpDate(), time.today())) {
                throw new BizException("批次已过有效期，不能放行");
            }
            // 留样地点（检查要点第 15 项）：批次已锁，再锁地点，和修改地点地址互斥
            site = com.cosmetic.scm.qms.RetainSites.pick(retainSites, req.retainSiteId());
            // 只查仓库 ID，不预载库存实体。库存由 change 锁定并按最新结存扣减。
            Long warehouseId = req.retainWarehouseId();
            if (warehouseId == null) {
                List<Long> ids = stocks.positiveWarehouseIds(b.getId());
                if (ids.isEmpty()) throw new BizException("库存不足，请核对该批次的入库记录");
                if (ids.size() > 1) throw new BizException("该批次在多个仓库有库存，请选择留样从哪个仓扣");
                warehouseId = ids.get(0);
            }
            retainWarehouse = lookup.warehouse(warehouseId);
            if (retainWarehouse.getKind() == WarehouseKind.RETURN) {
                throw new BizException("退货隔离区不能用于留样，请选择其他仓库");
            }
            inventory.change(b, warehouseId, BigDecimal.valueOf(req.retainQty()).negate(), TxnType.RETAIN, b.getBatchNo());
            d.setRetainWarehouseId(warehouseId);
            d.setChecklist((oem ? "受托厂放行已审核；" : "") + "出厂检验合格；批记录完整" + (record == null ? "" : record.hasRecord() ? "（系统记录 " + record.steps() + " 道工序）" : "（纸质记录）") + "；与备案一致");
            d.setRetainQty(req.retainQty());
            d.setRetainLocation(req.retainLocation().trim());
            d.setRetainUntil(ShelfLife.retainUntil(b.getExpDate()));
            b.setStatus(BatchStatus.RELEASED);
            RetainSample sample = new RetainSample();
            sample.setBatchId(b.getId());
            sample.setQty(d.getRetainQty());
            sample.setRemainingQty(d.getRetainQty());
            sample.setLocation(d.getRetainLocation());
            sample.setSiteId(site == null ? null : site.getId());
            sample.setRetainUntil(d.getRetainUntil());
            sample.setStatus(RetainStatus.HELD);
            sample.setCreatedBy(signer.getDisplayName());
            sample.setCreatedAt(time.now());
            retainSamples.save(sample);
        } else {
            b.setStatus(BatchStatus.REJECTED);
        }
        batches.save(b);
        decisions.save(d);
        for (var a : files) {
            ReleaseFile f = new ReleaseFile();
            f.setDecisionId(d.getId());
            f.setAttachmentId(a.getId());
            f.setFileName(a.getFileName());
            f.setSha256(a.getSha256());
            releaseFiles.save(f);
        }
        String detail = item.getName() + (d.getReportNo() == null ? "" : "，报告 " + d.getReportNo())
                + (d.getRetainQty() == null ? "" : "，留样 " + d.getRetainQty() + " 件存于 " + (site == null ? "" : site.getName() + " ") + d.getRetainLocation()
                + "，扣减仓库 " + retainWarehouse.getName() + "，保存至 " + d.getRetainUntil());
        if (oem) detail += "，受托厂质量安全负责人审核 " + review.status() + "（" + review.description() + "）";
        if (!files.isEmpty()) {
            detail += "，出厂检验报告文件：" + files.stream().map(com.cosmetic.scm.attachment.Attachment::getFileName).collect(Collectors.joining("、"));
        } else if (oem && req.decision() == Decision.RELEASED) {
            detail += "，没有选出厂检验报告文件";
        }
        if (label != null) {
            detail += "，标签生产企业核对 " + label.status() + (d.getLabelNote() == null ? "" : "（人工核对：" + d.getLabelNote() + "）");
        }
        if (factory != null) {
            detail += "，出厂检验项目核对：" + factory.description();
        }
        if (!filingNote.isEmpty()) {
            detail += "，" + filingNote;
        }
        if (record != null) {
            detail += record.hasRecord() ? "，批生产记录 " + record.moNo() + "（" + record.steps() + " 道工序" + (record.outOfLimit() > 0 ? "，其中 " + record.outOfLimit() + " 道过程检验超限" : "") + "）"
                    : "，系统里没有批生产记录，纸质记录：" + d.getBatchRecordNote();
        }
        if (d.getFactoryNote() != null) {
            detail += "，生产方提醒：" + d.getFactoryNote();
        }
        audit.log(req.decision() == Decision.RELEASED ? "成品上市放行" : frozen ? "冻结成品判不合格" : "成品不予放行", b.getBatchNo(), detail, req.note().trim());
        return single(b);
    }

    /** 确定印错生产企业的不能放行；说不准的默认只提醒，开关打开后要写人工核对说明。 */
    private void requireLabel(com.cosmetic.scm.plm.LabelChecks.Check label, String note) {
        if (label.blocking()) {
            throw new BizException(label.description() + "，不能上市放行。标签确实印错的判定不予放行；设计稿登记错了，在“标签设计稿”里更正标注的生产企业后再放行");
        }
        if ((requireLabelCheck || qmsPolicies.enabled("LABEL_REQUIRE_CHECK")) && label.status() != LabelMakerRule.Status.OK && (note == null || note.isBlank())) {
            throw new BizException(label.description() + "，请对照实物核对标签上的生产企业，写明人工核对说明后再放行");
        }
    }

    /** 可以选作出厂检验报告的文件：成品批次上的和它的生产单上的，新的在前。 */
    @Transactional(readOnly = true)
    public ReportFiles reportFiles(Long batchId) {
        Batch b = batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        var mo = orderOf(b);
        boolean oem = mo.filter(m -> m.getMoType() == com.cosmetic.scm.domain.MoType.OEM).isPresent();
        boolean reportFileRequired = requireReportFile && qmsPolicies.enabled("OEM_REQUIRE_REPORT_FILE", true);
        return new ReportFiles(oem, oem && reportFileRequired, candidateReports(b).stream().map(a -> new ReportFile(a.getId(), a.getFileName(),
                a.getOwnerType() == com.cosmetic.scm.domain.OwnerType.BATCH ? "成品批次" : (oem ? "委托单 " : "生产单 ") + b.getSourceNo(),
                a.getNote(), a.getUploadedBy(), a.getUploadedAt())).toList());
    }

    private java.util.Optional<com.cosmetic.scm.production.MfgOrder> orderOf(Batch b) {
        return b.getSourceType() == SourceType.MO ? mfgOrders.findByMoNo(b.getSourceNo()) : java.util.Optional.empty();
    }

    private List<com.cosmetic.scm.attachment.Attachment> candidateReports(Batch b) {
        List<com.cosmetic.scm.attachment.Attachment> list = new ArrayList<>(
                attachments.findByOwnerTypeAndOwnerIdOrderByIdDesc(com.cosmetic.scm.domain.OwnerType.BATCH, b.getId()));
        orderOf(b).ifPresent(m -> list.addAll(attachments.findByOwnerTypeAndOwnerIdOrderByIdDesc(com.cosmetic.scm.domain.OwnerType.MFG_ORDER, m.getId())));
        list.sort(java.util.Comparator.comparing(com.cosmetic.scm.attachment.Attachment::getId).reversed());
        return list;
    }

    private List<com.cosmetic.scm.attachment.Attachment> chosenReports(Batch b, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        var chosen = new java.util.HashSet<>(ids);
        List<com.cosmetic.scm.attachment.Attachment> files = candidateReports(b).stream().filter(a -> chosen.contains(a.getId())).toList();
        if (files.size() != chosen.size()) {
            throw new BizException("选的出厂检验报告不在批次 " + b.getBatchNo() + " 或它的生产单上，请刷新后重新选择");
        }
        return files;
    }

    /** 做这批成品的生产方现在有什么问题，放行弹窗用。期初导入的批次没有。 */
    @Transactional(readOnly = true)
    public List<String> factoryProblems(Long batchId) {
        return factoryProblems(batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次")));
    }

    /** 自产批次的批生产记录情况，放行弹窗和放行共用。outOfLimit：过程检验超限的工序数。 */
    public record BatchRecordCheck(Long moId, String moNo, boolean hasRecord, int steps, int outOfLimit, BigDecimal plannedQty, BigDecimal actualQty, String balanceNote) {
    }

    /** 不是自产的返回空。 */
    @Transactional(readOnly = true)
    public java.util.Optional<BatchRecordCheck> batchRecord(Long batchId) {
        return java.util.Optional.ofNullable(batchRecord(batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次"))));
    }

    private BatchRecordCheck batchRecord(Batch b) {
        return orderOf(b).filter(m -> m.getMoType() == com.cosmetic.scm.domain.MoType.OWN).map(m -> {
            var steps = recordSteps.findByMoIdOrderByStepNo(m.getId());
            return new BatchRecordCheck(m.getId(), m.getMoNo(), !steps.isEmpty(), steps.size(), (int) steps.stream().filter(s -> Boolean.FALSE.equals(s.getIpcPass())).count(),
                    m.getPlannedQty(), m.getActualQty(), m.getBalanceNote());
        }).orElse(null);
    }

    private List<String> factoryProblems(Batch b) {
        List<String> out = new ArrayList<>(problemsOf(b));
        bulkBatches(b).forEach(bulk -> problemsOf(bulk).forEach(p -> out.add("配制料体 " + bulk.getBatchNo() + " 的" + p)));
        return out;
    }

    private List<String> problemsOf(Batch b) {
        return b.getSourceType() != SourceType.MO || b.getPartnerId() == null ? List.of()
                : com.cosmetic.scm.oemsupervision.OemStops.problems(oemChanges, lookup.partner(b.getPartnerId()), time.today());
    }

    /** 这批成品灌装用的料体批次，返工过的沿谱系往上找；没有分段委托的为空。 */
    private List<Batch> bulkBatches(Batch fg) {
        List<Long> parents = com.cosmetic.scm.inventory.Lineage.upstream(genealogy, fg.getId()).stream()
                .map(com.cosmetic.scm.inventory.BatchGenealogy::getParentBatchId).filter(java.util.Objects::nonNull).distinct().toList();
        return batches.findAllById(parents).stream().filter(p -> lookup.item(p.getItemId()).getItemType() == ItemType.SF).toList();
    }

    /** 成品批次标签标注的生产企业核对，放行弹窗用。期初导入的批次没有。 */
    @Transactional(readOnly = true)
    public java.util.Optional<com.cosmetic.scm.plm.LabelChecks.Check> labelCheck(Long batchId) {
        Batch b = batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        return java.util.Optional.ofNullable(labelChecks.forBatches(List.of(b)).get(b.getId()));
    }

    /** 冻结：已冻结或不合格的批次跳过。返回实际冻结的批号。 */
    @Transactional
    public List<String> freeze(FreezeReq req, AppUser signer) {
        List<String> done = new ArrayList<>();
        for (String no : req.batchNos()) {
            Batch b = batches.lockByBatchNo(no == null ? null : no.trim()).orElseThrow(() -> BizException.notFound("批次 " + no + " "));
            if (b.getStatus() == BatchStatus.FROZEN || b.getStatus() == BatchStatus.REJECTED) {
                continue;
            }
            b.setStatusBeforeFreeze(b.getStatus());
            b.setStatus(BatchStatus.FROZEN);
            b.setFreezeReason(req.reason().trim());
            batches.save(b);
            done.add(b.getBatchNo());
        }
        if (done.isEmpty()) {
            throw new BizException("所选批次都已冻结或已判定不合格");
        }
        audit.log("冻结批次", String.join("、", done), "签批人 " + signer.getDisplayName(), req.reason().trim());
        return done;
    }

    @Transactional
    public BatchView unfreeze(Long batchId, UnfreezeReq req, AppUser signer) {
        Batch b = lockBatch(batchId);
        if (b.getStatus() != BatchStatus.FROZEN) {
            throw new BizException("批次 " + b.getBatchNo() + " 没有被冻结");
        }
        // 召回没结束就解冻，已召回的批次又能发货了
        if (recalls.existsByBatchIdAndStatus(b.getId(), com.cosmetic.scm.domain.CaseStatus.OPEN)) {
            throw new BizException("批次 " + b.getBatchNo() + " 有进行中的召回，要先关闭召回才能解冻");
        }
        BatchStatus back = b.getStatusBeforeFreeze() == null ? BatchStatus.QUARANTINE : b.getStatusBeforeFreeze();
        b.setStatus(back);
        b.setStatusBeforeFreeze(null);
        b.setFreezeReason(null);
        batches.save(b);
        audit.log("解冻批次", b.getBatchNo(), "恢复为" + back.getLabel() + "，签批人 " + signer.getDisplayName(), req.reason().trim());
        return single(b);
    }

    private Batch lockBatch(Long id) {
        return batches.lockById(id).orElseThrow(() -> BizException.notFound("批次"));
    }

    /** 微小偏差不挡放行；重大及以上的必须先关闭。 */
    /** 原料被冻结后，已发料的单子照样能完工。成品放行这一关要拦住，否则问题原料做的成品还是会上市。 */
    private void requireMaterialsUsable(Batch fg) {
        var upstream = com.cosmetic.scm.inventory.Lineage.upstream(genealogy, fg.getId());
        // 返工前的那批本来就是不合格的，看它用的物料有没有问题
        List<Long> reworked = com.cosmetic.scm.inventory.Lineage.reworkedFrom(fg.getItemId(), upstream);
        List<Long> parents = upstream.stream()
                .map(com.cosmetic.scm.inventory.BatchGenealogy::getParentBatchId).filter(java.util.Objects::nonNull).filter(id -> !reworked.contains(id)).distinct().toList();
        List<String> bad = batches.findAllById(parents).stream()
                .filter(p -> p.getStatus() == BatchStatus.FROZEN || p.getStatus() == BatchStatus.REJECTED)
                .map(p -> p.getBatchNo() + "（" + p.getStatus().getLabel() + "）").toList();
        if (!bad.isEmpty()) {
            throw new BizException("用到的物料批次 " + String.join("、", bad) + " 有问题，不能放行；调查清楚并解冻后再放行，或判定不合格");
        }
    }

    /**
     * 有已批准设计稿的包材，放行前要确认印刷内容与它一致；设计稿对应的配方已变，印刷的成分表可能不对，不能放行。
     * 没有设计稿的包材照旧。返回写进放行记录的核对说明。
     */
    private void requireNoOpenDeviation(Batch b) {
        // 分批完工的单子，生产过程中的偏差挂在当时的批次上，同一张单的其他批次也要等它关闭
        java.util.stream.Stream<Deviation> ofOrder = b.getSourceType() != SourceType.MO ? java.util.stream.Stream.empty()
                : mfgOrders.findByMoNo(b.getSourceNo()).stream().flatMap(m -> deviations.findByMoId(m.getId()).stream()).filter(d -> d.getStatus() == CaseStatus.OPEN);
        List<String> open = java.util.stream.Stream.concat(deviations.findByBatchIdAndStatus(b.getId(), CaseStatus.OPEN).stream(), ofOrder).distinct()
                .filter(x -> x.getLevel() != DeviationLevel.MINOR).map(Deviation::getDeviationNo).toList();
        if (!open.isEmpty()) {
            throw new BizException("批次 " + b.getBatchNo() + " 有未关闭的偏差：" + String.join("、", open) + "，关闭后才能放行");
        }
    }

    /** 返工的批次：原来那批不合格的重大偏差还没关，原因没有结论，返工后的也不能放行。 */
    private void requireReworkCauseClosed(Batch b) {
        List<Long> from = com.cosmetic.scm.inventory.Lineage.reworkedFrom(b.getItemId(), com.cosmetic.scm.inventory.Lineage.upstream(genealogy, b.getId()));
        batches.findAllById(from).forEach(this::requireNoOpenDeviation);
    }

    private QualityDecision newDecision(Batch b, QcStage stage, Decision decision, String reportNo, String note,
                                        AppUser signer) {
        QualityDecision d = new QualityDecision();
        d.setBatchId(b.getId());
        d.setStage(stage);
        d.setDecision(decision);
        d.setReportNo(reportNo == null || reportNo.isBlank() ? null : reportNo.trim());
        d.setNote(note.trim());
        d.setSignedById(signer.getId());
        d.setSignedByName(signer.getDisplayName());
        d.setSignedAt(time.now());
        return d;
    }

    private BatchView single(Batch b) {
        return inventory.toViews(List.of(b)).get(0);
    }

    private List<DecisionView> toViews(List<QualityDecision> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(QualityDecision::getBatchId).distinct().toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, List<String>> files = releaseFiles.findByDecisionIdInOrderById(list.stream().map(QualityDecision::getId).toList()).stream()
                .collect(Collectors.groupingBy(ReleaseFile::getDecisionId, Collectors.mapping(ReleaseFile::getFileName, Collectors.toList())));
        return list.stream().map(d -> {
            Batch b = bm.get(d.getBatchId());
            Item i = im.get(b.getItemId());
            return new DecisionView(d.getId(), b.getId(), b.getBatchNo(), i.getName(), d.getStage(), d.getStage().getLabel(),
                    d.getDecision(), d.getDecision().getLabel(), d.getReportNo(), d.getNote(), d.getChecklist(),
                    d.getRetainQty(), d.getRetainWarehouseId(), d.getRetainLocation(), d.getRetainUntil(), d.getSignedByName(), d.getSignedAt(),
                    d.getFactoryNote(), files.getOrDefault(d.getId(), List.of()));
        }).toList();
    }
}
