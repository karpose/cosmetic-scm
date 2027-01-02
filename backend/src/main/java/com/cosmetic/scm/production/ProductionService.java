package com.cosmetic.scm.production;

import com.cosmetic.scm.common.Qty;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStage;
import com.cosmetic.scm.domain.MaterialReturnStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.rules.OemOrderRule;
import com.cosmetic.scm.domain.OemStage;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.BatchRecordRule;
import com.cosmetic.scm.domain.rules.ExtLots;
import com.cosmetic.scm.domain.rules.FefoAllocator;
import com.cosmetic.scm.domain.rules.ReportDiff;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchGenealogy;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.GenealogyRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.BomLine;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.mes.MesService;
import com.cosmetic.scm.oemportal.OemProgress;
import com.cosmetic.scm.oemportal.OemProgressRepository;
import com.cosmetic.scm.oemportal.OemReport;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.plm.FormulaVersion;
import com.cosmetic.scm.plm.FormulaVersionRepository;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 生产与委托：自产工单和委托生产单走同一流程。
 * 品牌供料部分按 FEFO 从自有仓发料；若受托厂配置了寄存仓，发料同步入寄存仓并在完工时自动核销；
 * 生产过程中支持超耗补料与余料退库；工厂代采部分在完工时登记受托厂的原料批号。完工批次一律进入“待上市放行”。
 */
@Service
@RequiredArgsConstructor
public class ProductionService implements ProductionOrderCreator {

    /** 实际产量 / 计划产量 超出此区间时，必须填写物料平衡说明（GMP 第四十一条）。 */
    public static final BigDecimal YIELD_MIN = new BigDecimal("0.95");
    public static final BigDecimal YIELD_MAX = new BigDecimal("1.02");

    /** 寄存仓里报废、丢失的数量，记成负的发料明细：之后退库、取消、完工都按剩下的算。 */
    static final String LOSS = "LOSS";

    /** 没用完、留在受托厂寄存仓的数量，也记成负的发料明细；库存不动，下一张单可以用。 */
    static final String KEEP = "KEEP";

    /** 分批完工时已经用到前面批次里的数量，记成负的发料明细，剩下的留给后续批次。统计发了多少、用了多少时不算这一种。 */
    static final String USE = "USE";

    static final String APPROVAL_REASON = "计划数量达到审批线";

    private final MfgOrderRepository orders;
    private final com.cosmetic.scm.sourcing.SupplierPriceRepository supplierPrices;
    private final com.cosmetic.scm.sourcing.SupplyTerms supplyTerms;
    private final MfgIssueRepository issues;
    private final MasterService master;
    private final MasterLookup lookup;
    private final com.cosmetic.scm.master.ItemRepository items;
    private final WarehouseRepository warehouses;
    private final InventoryService inventory;
    private final BatchRepository batches;
    private final GenealogyRepository genealogy;
    private final OemProgressRepository oemProgress;
    private final OemReportRepository oemReports;
    private final FormulaVersionRepository formulaVersions;
    private final DeviationRepository deviations;
    private final MesService mes;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final com.cosmetic.scm.oemportal.OemReportMaterialRepository oemReportMaterials;
    private final com.cosmetic.scm.oemportal.OemReportLeftoverRepository oemReportLeftovers;
    private final OemMaterialReceiptRepository receipts;
    private final ConsignmentStock consignment;
    private final MoFeeChangeRepository feeChanges;
    private final com.cosmetic.scm.security.UserRepository users;
    private final com.cosmetic.scm.oemcontract.OemContractRepository oemContracts;
    private final com.cosmetic.scm.oemcontract.OemContractProductRepository oemContractProducts;
    private final com.cosmetic.scm.quality.QualitySpecRepository qualitySpecs;
    private final com.cosmetic.scm.oemsupply.OemSpecAckRepository oemSpecAcks;
    private final com.cosmetic.scm.recall.RecallRepository recalls;
    private final com.cosmetic.scm.oemsupervision.OemChangeRepository oemChanges;
    private final com.cosmetic.scm.plm.ConsistencyChecks consistency;
    private final com.cosmetic.scm.plm.ProductFilingRepository filings;
    private final com.cosmetic.scm.plm.FilingFactoryRepository filingFactories;
    private final MoOutputRepository outputs;
    private final MoChangeRepository changes;
    private final MoFactoryReplyRepository factoryReplies;
    private final com.cosmetic.scm.purchase.PurchaseRuleRepository rules;
    private final OwnProductionRepository own;
    private final MaterialReturnRepository returns;
    private final com.cosmetic.scm.common.QmsPolicies qmsPolicies;

    /** 打开后，委托单必须有覆盖这个成品的有效委托生产合同（默认只提醒）。 */
    @org.springframework.beans.factory.annotation.Value("${scm.oem.require-contract-for-order:false}")
    private boolean requireContract;

    /** 打开后，委托单首次发料前，受托厂要确认过每个品牌供料物料的现行验收标准（默认只提醒，检查要点第 12 项）。 */
    @org.springframework.beans.factory.annotation.Value("${scm.oem.require-spec-ack-for-issue:false}")
    private boolean requireSpecAck;

    public record CreateMoReq(@NotNull Long factoryId, @NotNull Long fgItemId,
                              @NotNull @Positive @Qty BigDecimal plannedQty, LocalDate plannedDate,
                              com.cosmetic.scm.domain.MoStage stage) {
        /** 不写工序的是全部工序一起委托。 */
        public CreateMoReq(Long factoryId, Long fgItemId, BigDecimal plannedQty, LocalDate plannedDate) {
            this(factoryId, fgItemId, plannedQty, plannedDate, null);
        }
    }

    public record ExtMaterialReq(@NotNull Long itemId,
                                 @NotBlank(message = "请填写受托厂原料批号") @Size(max = 60) String extBatchNo,
                                 @NotNull @Positive @Qty BigDecimal qty) {
    }

    /**
     * diffNote：和受托厂申报不一致时的原因；mfgDateNote：生产日期早于发料日期时的说明。
     * moreBatches：分批完工，这张单还有后续批次，这时 used 填这一批用掉的品牌供料，leftovers 留到最后一批再填。
     */
    public record CompleteReq(@NotNull @Positive @Qty BigDecimal actualQty,
                              LocalDate mfgDate,
                              @Size(max = 60) String extBatchNo,
                              @NotNull Long warehouseId,
                              boolean oemReleased,
                              @Size(max = 300) String balanceNote,
                              @Valid List<ExtMaterialReq> extMaterials,
                              @Qty BigDecimal receivedQty,
                              @Size(max = 300) String receivedNote,
                              @Size(max = 300) String diffNote,
                              @Size(max = 300) String mfgDateNote,
                              @Valid List<LeftoverReq> leftovers,
                              Boolean moreBatches,
                              @Valid List<LeftoverReq> used) {
        public CompleteReq(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, Long warehouseId,
                           boolean oemReleased, String balanceNote, List<ExtMaterialReq> extMaterials,
                           BigDecimal receivedQty, String receivedNote, String diffNote, String mfgDateNote, List<LeftoverReq> leftovers) {
            this(actualQty, mfgDate, extBatchNo, warehouseId, oemReleased, balanceNote, extMaterials, receivedQty, receivedNote, diffNote, mfgDateNote, leftovers, null, null);
        }

        public CompleteReq(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, Long warehouseId,
                           boolean oemReleased, String balanceNote, List<ExtMaterialReq> extMaterials,
                           BigDecimal receivedQty, String receivedNote, String diffNote, String mfgDateNote) {
            this(actualQty, mfgDate, extBatchNo, warehouseId, oemReleased, balanceNote, extMaterials, receivedQty, receivedNote, diffNote, mfgDateNote, null);
        }

        public CompleteReq(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, Long warehouseId,
                           boolean oemReleased, String balanceNote, List<ExtMaterialReq> extMaterials) {
            this(actualQty, mfgDate, extBatchNo, warehouseId, oemReleased, balanceNote, extMaterials, null, null);
        }

        public CompleteReq(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, Long warehouseId,
                           boolean oemReleased, String balanceNote, List<ExtMaterialReq> extMaterials,
                           BigDecimal receivedQty, String receivedNote) {
            this(actualQty, mfgDate, extBatchNo, warehouseId, oemReleased, balanceNote, extMaterials, receivedQty, receivedNote, null, null);
        }
    }

    /** 品牌供料的一个批次和数量：完工时没用完、留在受托厂寄存仓的，或者分批完工时这一批用掉的。 */
    public record LeftoverReq(@NotNull(message = "请选择物料批次") Long batchId,
                              @NotNull(message = "请填写物料数量") @Positive @Qty BigDecimal qty) {
    }

    /** 分批完工后不再生产剩下的数量。 */
    public record FinishReq(@NotBlank(message = "请填写为什么不再生产、差的数量怎么处理") @Size(max = 300) String note) {
    }

    public record CancelReq(@NotBlank(message = "请填写取消原因") @Size(max = 300) String reason) {
    }

    public record SupplementReq(@NotNull Long itemId,
                                @NotNull @Positive @Qty BigDecimal qty,
                                @NotBlank(message = "请填写补料原因") @Size(max = 300) String reason) {
    }

    public record ReturnMaterialReq(@NotNull Long batchId,
                                    @NotNull Long warehouseId,
                                    @NotNull @Positive @Qty BigDecimal qty,
                                    @NotBlank(message = "请填写退库原因") @Size(max = 300) String reason,
                                    Boolean keepAtFactory) {
        public ReturnMaterialReq(Long batchId, Long warehouseId, BigDecimal qty, String reason) {
            this(batchId, warehouseId, qty, reason, null);
        }
    }

    public record PickView(Long batchId, String batchNo, Long warehouseId, String warehouseName, BigDecimal qty,
                           LocalDate expDate) {
    }

    public record IssueLogView(Long id, String issueType, String issueTypeLabel, Long itemId, String itemCode,
                               String itemName, String unit, Long batchId, String batchNo, Long warehouseId,
                               String warehouseName, BigDecimal qty, String reason, String createdBy,
                               LocalDateTime createdAt) {
    }

    public record OemConsignmentRow(Long factoryId, String factoryName, Long warehouseId, String warehouseCode,
                                    String warehouseName, Long batchId, String batchNo, Long itemId, String itemCode,
                                    String itemName, String itemType, String unit, BigDecimal qty,
                                    BatchStatus status, String statusLabel, LocalDate expDate,
                                    BigDecimal unitCost, BigDecimal value,
                                    BigDecimal held, BigDecimal free, List<String> moNos, boolean expired, boolean artworkOutdated, boolean reusable) {
    }

    /**
     * 超耗台账页面：最近 {@link #VARIANCE_RECENT_ORDERS} 张单的全部明细，加上所有超耗的明细（超耗要处理，不因为单子旧就藏起来）。
     * orderCount、overuseCount 按全部单子算；全部明细走导出。
     */
    public record MaterialVarianceView(List<MaterialVarianceRow> rows, int orderCount, int recentOrderCount,
                                       long overuseCount) {
    }

    public static final int VARIANCE_RECENT_ORDERS = 300;

    /** 整批报废的单子也算：标准用量是 0，净发料全部算超耗。 */
    private static final List<MoStatus> VARIANCE_STATUSES = List.of(MoStatus.ISSUED, MoStatus.COMPLETED, MoStatus.SCRAPPED);

    public record MaterialVarianceRow(Long moId, String moNo, MoType moType, String moTypeLabel,
                                      Long factoryId, String factoryName, Long fgItemId, String fgCode, String fgName,
                                      MoStatus moStatus, String moStatusLabel, BigDecimal plannedQty, BigDecimal actualQty,
                                      Long itemId, String itemCode, String itemName, String unit,
                                      BigDecimal standardQty, BigDecimal netIssuedQty, BigDecimal varianceQty,
                                      BigDecimal variancePct, String state, String stateLabel,
                                      BigDecimal unitCost, BigDecimal varianceCost) {
    }

    public record ExtLotView(String extBatchNo, BigDecimal qty) {
    }

    /**
     * extBatchNo 是全部代采批号合在一起的文字，extQty 是合计用量，逐个批号在 extLots。
     * issuedQty 是净发料合计，usedQty 是其中已经用到前面完工批次里的，picks 只列还没核销的。
     */
    public record RequirementView(Long itemId, String itemCode, String itemName, String unit, SupplyMode supplyMode,
                                  String supplyLabel, BigDecimal requiredQty, BigDecimal issuedQty,
                                  List<PickView> picks, BigDecimal shortQty, String extBatchNo, BigDecimal extQty,
                                  List<ExtLotView> extLots, BigDecimal usedQty) {

        /** 给受托厂看的：不带品牌方的仓库名称；还没发料的不带批次预览和缺料数量，那是品牌方的库存情况。 */
        public RequirementView forFactory(boolean planned) {
            List<PickView> visible = planned ? List.of() : picks.stream()
                    .map(p -> new PickView(p.batchId(), p.batchNo(), null, null, p.qty(), p.expDate())).toList();
            return new RequirementView(itemId, itemCode, itemName, unit, supplyMode, supplyLabel, requiredQty, issuedQty, visible,
                    planned ? null : shortQty, extBatchNo, extQty, extLots, usedQty);
        }
    }

    public record MoView(Long id, String moNo, MoType moType, String moTypeLabel, Long factoryId, String factoryName,
                         Long fgItemId, String fgCode, String fgName, BigDecimal plannedQty, LocalDate plannedDate,
                         MoStatus status, String statusLabel, String outBatchNo, BigDecimal actualQty,
                         BigDecimal receivedQty, String receivedNote,
                         BigDecimal yieldPct, BigDecimal processingUnitFee, BigDecimal processingTaxRate,
                         String createdBy, LocalDateTime createdAt,
                         String oemStageLabel, OemReportStatus oemReportStatus, String oemReportStatusLabel,
                         String cancelReason, String cancelledBy, LocalDateTime cancelledAt,
                         LocalDate issuedOn, String mfgDateNote,
                         String scrapReason, String scrappedBy, LocalDateTime scrappedAt,
                         PoApproval approvalStatus, String approvalStatusLabel, String approvalReason, String approvedBy,
                         LocalDateTime approvedAt, String approvalNote, int revisionNo, LocalDateTime revisedAt,
                         com.cosmetic.scm.domain.rules.OemOrderRule.ReplyState replyState, String replyStateLabel, boolean changePending,
                         List<OutputView> outputs, String finishNote, LocalDate firstPromisedDate, LocalDate promisedDate, ReworkView rework,
                         com.cosmetic.scm.domain.MoStage stage, String stageLabel, String unit, String productName, String bulkName,
                         com.cosmetic.scm.domain.ShelfFrom shelfFrom, String balanceNote) {
    }

    /** 一次完工入库的成品批次。 */
    public record OutputView(Long id, int seqNo, Long batchId, String batchNo, String extBatchNo, LocalDate mfgDate, BigDecimal actualQty,
                             BigDecimal receivedQty, String receivedNote, BatchStatus batchStatus, String batchStatusLabel, LocalDateTime createdAt, LocalDate reworkDate) {
    }

    /** factoryProblems：生产方现在的问题（不在合格名录、许可证过期、已停止委托），没有的为空。 */
    public record MoDetail(MoView mo, List<RequirementView> requirements, Integer formulaVersionNo,
                           String oemWarehouseName, List<IssueLogView> issueLogs, List<String> factoryProblems, List<ReworkMaterial> reworkMaterials,
                           List<MaterialReturnService.ReturnView> returns) {

        /** 不能看配方的岗位不给物料需求和领料明细：除以计划数量就是每件用量。 */
        public MoDetail withoutFormula() {
            return new MoDetail(mo, List.of(), formulaVersionNo, oemWarehouseName, List.of(), factoryProblems, List.of(), List.of());
        }
    }

    /** 返工时可以另外领的品牌供料（换包材等），按成品配方列，没有理论用量。 */
    public record ReworkMaterial(Long itemId, String itemCode, String itemName, String unit) {
    }

    /** 返工单领用的那批不合格成品。 */
    public record ReworkView(Long batchId, String batchNo, String extBatchNo, LocalDate mfgDate, LocalDate expDate,
                             String reason, String assessment, String plan, String docNo) {
    }

    private record Requirement(BomLine line, Item item, SupplyMode mode, BigDecimal qty) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public List<MoView> list() {
        return views(orders.findTop300ByOrderByIdDesc());
    }

    /** 全部生产单，导出用（页面列表只取最近 300 张）。 */
    @Transactional(readOnly = true)
    public List<MoView> listAll() {
        return views(orders.findAllByOrderByIdDesc());
    }

    List<MoView> views(List<MfgOrder> list) {
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Extra extra = extra(list);
        // 受托厂门户回传的最新进度和申报状态，列表上直接显示
        List<Long> ids = list.stream().map(MfgOrder::getId).toList();
        Map<Long, String> stages = new java.util.HashMap<>();
        Map<Long, OemReportStatus> reportStates = new java.util.HashMap<>();
        if (!ids.isEmpty()) {
            for (OemProgress p : oemProgress.findByMoIdInOrderByIdAsc(ids)) {
                if (p.getStage() != OemStage.NOTE) {
                    stages.put(p.getMoId(), p.getStage().getLabel());
                }
            }
            for (OemReport r : oemReports.findByMoIdInOrderByIdAsc(ids)) {
                reportStates.put(r.getMoId(), r.getStatus());
            }
        }
        return list.stream().map(m -> toView(m, im, pm, extra, stages.get(m.getId()), reportStates.get(m.getId()))).toList();
    }

    /** 生产单详情。已计划的单据给出 FEFO 发料预览；已发料的给出实际净发料批次及发料/补料/退库记录。 */
    @Transactional(readOnly = true)
    public MoDetail detail(Long moId) {
        MfgOrder mo = require(moId);
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        List<MfgIssue> done = issues.findByMoIdOrderByIdAsc(moId);
        Map<Long, Batch> issuedBatches = batches.findAllById(done.stream().map(MfgIssue::getBatchId).distinct().toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        List<Long> outIds = outputs.findByMoIdOrderBySeqNo(moId).stream().map(MoOutput::getBatchId).toList();
        List<BatchGenealogy> gen = outIds.isEmpty() ? List.of() : genealogy.findByChildBatchIdIn(outIds);
        List<Long> own = ownWarehouseIds();
        Warehouse oemWh = mo.getStatus() == MoStatus.PLANNED ? consignmentWarehouse(mo) : null;

        List<RequirementView> reqs = new ArrayList<>();
        for (Requirement r : requirements(mo)) {
            List<PickView> picks = new ArrayList<>();
            BigDecimal issued = BigDecimal.ZERO;
            BigDecimal used = BigDecimal.ZERO;
            BigDecimal shortQty = BigDecimal.ZERO;
            List<ExtLotView> extLots = new ArrayList<>();
            if (r.mode() == SupplyMode.BRAND) {
                if (mo.getStatus() == MoStatus.PLANNED) {
                    Supply a = supply(mo, r, r.qty(), own, oemWh, false);
                    for (FefoAllocator.Pick p : a.all()) {
                        picks.add(new PickView(p.batchId(), p.batchNo(), p.warehouseId(), wm.get(p.warehouseId()).getName(),
                                p.qty(), p.expDate()));
                    }
                    shortQty = a.shortQty();
                } else {
                    Map<String, BigDecimal> netByKey = new LinkedHashMap<>();
                    Map<String, MfgIssue> sampleByKey = new LinkedHashMap<>();
                    for (MfgIssue i : done) {
                        if (i.getItemId().equals(r.item().getId())) {
                            String key = i.getBatchId() + "-" + i.getWarehouseId();
                            netByKey.merge(key, i.getQty(), BigDecimal::add);
                            sampleByKey.putIfAbsent(key, i);
                            if (USE.equals(i.getIssueType())) {
                                used = used.subtract(i.getQty());
                            } else {
                                issued = issued.add(i.getQty());
                            }
                        }
                    }
                    for (Map.Entry<String, BigDecimal> e : netByKey.entrySet()) {
                        if (e.getValue().signum() <= 0) {
                            continue;
                        }
                        MfgIssue s = sampleByKey.get(e.getKey());
                        Batch b = issuedBatches.get(s.getBatchId());
                        picks.add(new PickView(b.getId(), b.getBatchNo(), s.getWarehouseId(),
                                wm.get(s.getWarehouseId()).getName(), e.getValue(), b.getExpDate()));
                    }
                }
            } else {
                for (BatchGenealogy g : gen) {
                    if (g.getSupplyMode() == SupplyMode.OEM && g.getItemId().equals(r.item().getId())) {
                        extLots.add(new ExtLotView(g.getExtBatchNo(), g.getQty()));
                    }
                }
            }
            reqs.add(new RequirementView(r.item().getId(), r.item().getCode(), r.item().getName(), r.item().getUnit(),
                    r.mode(), r.mode().getLabel(), r.qty(), issued, picks, shortQty,
                    extLots.isEmpty() ? null : extLots.stream().map(ExtLotView::extBatchNo).collect(Collectors.joining("、")),
                    extLots.isEmpty() ? null : extLots.stream().map(ExtLotView::qty).reduce(BigDecimal.ZERO, BigDecimal::add), extLots, used));
        }
        List<IssueLogView> logs = new ArrayList<>();
        for (MfgIssue i : done) {
            Item it = im.get(i.getItemId());
            Batch b = issuedBatches.get(i.getBatchId());
            Warehouse w = wm.get(i.getWarehouseId());
            String type = i.getIssueType() == null ? "INITIAL" : i.getIssueType();
            logs.add(new IssueLogView(i.getId(), type, issueTypeLabel(type), i.getItemId(),
                    it == null ? null : it.getCode(), it == null ? null : it.getName(), it == null ? null : it.getUnit(),
                    i.getBatchId(), b == null ? null : b.getBatchNo(), i.getWarehouseId(),
                    w == null ? null : w.getName(), i.getQty(), i.getReason(), i.getCreatedBy(), i.getCreatedAt()));
        }
        String oemWhName = mo.getOemWarehouseId() == null ? null
                : (wm.get(mo.getOemWarehouseId()) == null ? null : wm.get(mo.getOemWarehouseId()).getName());
        Integer versionNo = mo.getFormulaVersionId() == null ? null
                : formulaVersions.findById(mo.getFormulaVersionId()).map(FormulaVersion::getVersionNo).orElse(null);
        // 只有没完工的单子才提醒；完工以后看上市放行当时记下的
        List<String> problems = mo.getStatus() == MoStatus.PLANNED || mo.getStatus() == MoStatus.ISSUED
                ? com.cosmetic.scm.oemsupervision.OemStops.problems(oemChanges, pm.get(mo.getFactoryId()), time.today()) : List.of();
        List<ReworkMaterial> extra = !mo.rework() ? List.of() : formulaRequirements(mo).stream().filter(r -> r.mode() == SupplyMode.BRAND)
                .map(r -> new ReworkMaterial(r.item().getId(), r.item().getCode(), r.item().getName(), r.item().getUnit())).toList();
        List<MaterialReturnService.ReturnView> back = returns.findByMoIdOrderByIdDesc(moId).stream()
                .map(x -> MaterialReturnService.view(x, mo, im.get(x.getItemId()), issuedBatches.get(x.getBatchId()), wm.get(x.getWarehouseId()))).toList();
        return new MoDetail(toView(mo, im, pm), reqs, versionNo, oemWhName, logs, problems, extra, back);
    }

    /** 委外寄售料账：各受托厂寄存仓里的原料和包材，分开记在委托单上的和余料（价格字段按 PriceAccess 权限控制）。 */
    @Transactional(readOnly = true)
    public List<OemConsignmentRow> oemConsignment() {
        Map<Long, Warehouse> oemWhs = warehouses.findByKind(WarehouseKind.OEM).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity()));
        Map<Long, Partner> pm = lookup.partnerMap();
        boolean showPrice = com.cosmetic.scm.security.PriceAccess.allowed();
        Map<Long, BigDecimal> costs = showPrice ? master.unitCosts() : Map.of();
        return consignment.of(oemWhs.values()).stream().map(l -> {
            Warehouse w = oemWhs.get(l.warehouseId());
            Partner f = w.getPartnerId() == null ? null : pm.get(w.getPartnerId());
            Batch b = l.batch();
            Item i = l.item();
            BigDecimal unitCost = costs.get(i.getId());
            return new OemConsignmentRow(w.getPartnerId(), f == null ? "未关联受托厂" : f.getName(),
                    w.getId(), w.getCode(), w.getName(), b.getId(), b.getBatchNo(), i.getId(), i.getCode(),
                    i.getName(), i.getItemType().name(), i.getUnit(), l.qty(), b.getStatus(), b.getStatus().getLabel(), b.getExpDate(),
                    unitCost, unitCost == null ? null : unitCost.multiply(l.qty()).setScale(2, RoundingMode.HALF_UP),
                    l.held(), l.free(), l.moNos(), l.expired(), l.artworkOutdated(), l.reusable());
        }).toList();
    }

    /** 生产与委外物料超耗与平衡台账：对比每张已发料/已完工工单的品牌供料理论标耗与净发料量（差异金额按 PriceAccess 权限控制）。 */
    @Transactional(readOnly = true)
    public List<MaterialVarianceRow> materialVariance() {
        List<MfgOrder> mos = orders.findByStatusInOrderByIdDesc(VARIANCE_STATUSES);
        return computeMaterialVariance(mos, com.cosmetic.scm.security.PriceAccess.allowed(), false);
    }

    /** 页面用：数据多时只带最近的单子和全部超耗，见 {@link MaterialVarianceView}。 */
    @Transactional(readOnly = true)
    public MaterialVarianceView materialVarianceView() {
        List<MfgOrder> mos = orders.findByStatusInOrderByIdDesc(VARIANCE_STATUSES);
        List<MaterialVarianceRow> all = computeMaterialVariance(mos, com.cosmetic.scm.security.PriceAccess.allowed(), false);
        java.util.Set<Long> recent = mos.stream().limit(VARIANCE_RECENT_ORDERS).map(MfgOrder::getId)
                .collect(java.util.stream.Collectors.toSet());
        List<MaterialVarianceRow> rows = all.stream()
                .filter(r -> recent.contains(r.moId()) || "OVERUSE".equals(r.state()))
                .toList();
        long overuse = all.stream().filter(r -> "OVERUSE".equals(r.state())).count();
        return new MaterialVarianceView(rows, mos.size(), recent.size(), overuse);
    }

    /** 指定生产单的超耗明细，不带金额。受托厂评分用。 */
    @Transactional(readOnly = true)
    public List<MaterialVarianceRow> varianceOf(List<MfgOrder> mos) {
        return computeMaterialVariance(mos, false, false);
    }

    /** 供委外对账单预览调用：返回指定已完工委外工单中存在品牌供料超耗（netIssued > standard）的明细及超耗金额。 */
    @Transactional(readOnly = true)
    public List<MaterialVarianceRow> overuseForSettlement(java.util.Collection<Long> moIds) {
        if (moIds == null || moIds.isEmpty()) {
            return List.of();
        }
        // 分批完工还没结束的，后面的批次还要用料，现在比不出超耗
        return computeMaterialVariance(orders.findAllById(moIds).stream().filter(m -> m.getStatus() != MoStatus.ISSUED).toList(), true, true);
    }

    private List<MaterialVarianceRow> computeMaterialVariance(List<MfgOrder> mos, boolean showPrice, boolean onlyOveruse) {
        if (mos.isEmpty()) {
            return List.of();
        }
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, BigDecimal> costs = showPrice ? master.unitCosts() : Map.of();
        List<Long> moIds = mos.stream().map(MfgOrder::getId).toList();
        Map<String, BigDecimal> netByMoItem = new java.util.HashMap<>();
        for (MfgIssue i : issues.findByMoIdIn(moIds)) {
            // 寄存仓里报废、丢失的也是用掉的料，算在这张单的耗用里；分批核销到前面批次的同样是用掉的
            if (LOSS.equals(i.getIssueType()) || USE.equals(i.getIssueType())) {
                continue;
            }
            netByMoItem.merge(i.getMoId() + ":" + i.getItemId(), i.getQty(), BigDecimal::add);
        }
        // 用量按配方版本读，同一版本只查一次（几千张单一般只有几个版本，逐单查库在总览里要好几秒）
        Map<Long, List<BomLine>> versionLines = new java.util.HashMap<>();
        Map<Long, List<BomLine>> currentLines = new java.util.HashMap<>();
        List<MaterialVarianceRow> rows = new ArrayList<>();
        for (MfgOrder mo : mos) {
            if (mo.rework()) {
                continue; // 返工领的是整批成品，没有标准用量可比
            }
            Item fg = im.get(mo.getFgItemId());
            Partner f = pm.get(mo.getFactoryId());
            BigDecimal baseQty = mo.getStatus() == MoStatus.SCRAPPED ? BigDecimal.ZERO : (mo.getStatus() == MoStatus.COMPLETED && mo.getActualQty() != null && mo.getActualQty().signum() > 0)
                    ? mo.getActualQty() : mo.getPlannedQty();
            List<BomLine> lines = OrderLines.of(mo, mo.getFormulaVersionId() == null
                    ? currentLines.computeIfAbsent(mo.getProductId(), master::bomLines)
                    : versionLines.computeIfAbsent(mo.getFormulaVersionId(), master::versionLines), im);
            for (BomLine l : lines) {
                SupplyMode mode = mo.getMoType() == MoType.OWN ? SupplyMode.BRAND : l.getSupplyMode();
                if (mode != SupplyMode.BRAND) {
                    continue;
                }
                Item mat = im.get(l.getItemId());
                if (mat == null) {
                    continue;
                }
                BigDecimal stdQty = l.getQtyPer().multiply(baseQty).setScale(4, RoundingMode.UP);
                BigDecimal netIssued = netByMoItem.getOrDefault(mo.getId() + ":" + l.getItemId(), BigDecimal.ZERO);
                BigDecimal variance = netIssued.subtract(stdQty);
                if (onlyOveruse && variance.signum() <= 0) {
                    continue;
                }
                BigDecimal varPct = stdQty.signum() > 0
                        ? variance.multiply(BigDecimal.valueOf(100)).divide(stdQty, 1, RoundingMode.HALF_UP)
                        : null;
                String state = variance.signum() > 0 ? "OVERUSE" : variance.signum() < 0 ? "SAVING" : "BALANCED";
                String stateLabel = variance.signum() > 0 ? "超耗" : variance.signum() < 0 ? "节余" : "平衡";
                BigDecimal unitCost = showPrice ? costs.get(l.getItemId()) : null;
                BigDecimal varCost = unitCost == null ? null : variance.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
                rows.add(new MaterialVarianceRow(mo.getId(), mo.getMoNo(), mo.getMoType(), mo.getMoType().getLabel(),
                        mo.getFactoryId(), f == null ? "-" : f.getName(), mo.getFgItemId(),
                        fg == null ? "-" : fg.getCode(), fg == null ? "-" : fg.getName(),
                        mo.getStatus(), mo.getStatus().getLabel(), mo.getPlannedQty(), mo.getActualQty(),
                        mat.getId(), mat.getCode(), mat.getName(), mat.getUnit(),
                        stdQty, netIssued, variance, varPct, state, stateLabel, unitCost, varCost));
            }
        }
        return rows;
    }

    // ---------- 写操作 ----------

    @Override
    @Transactional
    public MoView create(CreateMoReq req) {
        LocalDate today = time.today();
        Partner factory = lookup.partner(req.factoryId());
        if (factory.getKind() != PartnerKind.OEM && factory.getKind() != PartnerKind.OWN_FACTORY) {
            throw new BizException(factory.getName() + " 不是生产方，请选择受托生产企业或自有工厂");
        }
        if (factory.getKind() == PartnerKind.OWN_FACTORY) {
            // 共享锁：和关闭自有生产互斥，否则刚关掉又多出一张没完工的自产工单
            OwnProductionService.requireOn(own.lockShared(), "下自产工单");
        }
        Item chosen = lookup.item(req.fgItemId());
        if (chosen.getItemType() != ItemType.FG && chosen.getItemType() != ItemType.SF) {
            throw new BizException(chosen.getName() + " 不是成品");
        }
        MoStage stage = req.stage() != null ? req.stage() : chosen.getItemType() == ItemType.SF ? MoStage.BULK : MoStage.WHOLE;
        if (chosen.getItemType() == ItemType.SF && stage != MoStage.BULK) {
            throw new BizException(chosen.getName() + " 是半成品，只能下“料体配制”的单子；要灌装的请选成品");
        }
        Item bulk = stage == MoStage.WHOLE ? null : bulkOf(chosen);
        // 配制料体的单子做的是半成品，其他的是成品
        Item fg = stage == MoStage.BULK ? bulk : chosen;
        String filingNote = requireOrderable(factory, fg, stage, "下生产单");
        ContractBasis basis = contractBasis(factory, fg, stage, "下委托单");
        // 起订量、订货倍数和生产周期只提醒；没填计划日期的按登记的周期算
        var terms = supplyTerms.of(factory.getId(), List.of(fg.getId()));
        Integer lead = terms.lead(factory.getId(), fg.getId());
        LocalDate plannedDate = req.plannedDate() != null ? req.plannedDate() : lead == null ? today : today.plusDays(lead);
        List<String> reminders = new ArrayList<>(terms.problems(factory.getId(), fg.getId(), fg.getName(), req.plannedQty(), fg.getUnit()));
        String early = com.cosmetic.scm.sourcing.SupplyTerms.tooEarly("计划日期", plannedDate, today, lead);
        if (early != null) {
            reminders.add(early);
        }
        MfgOrder mo = new MfgOrder();
        mo.setMoNo(docNo.next("MO", today));
        mo.setMoType(factory.getKind() == PartnerKind.OWN_FACTORY ? MoType.OWN : MoType.OEM);
        mo.setFactoryId(factory.getId());
        mo.setFgItemId(fg.getId());
        mo.setStage(stage);
        mo.setBulkItemId(bulk == null ? null : bulk.getId());
        mo.setProductId(product(fg).getId());
        mo.setPlannedQty(req.plannedQty());
        mo.setPlannedDate(plannedDate);
        mo.setFormulaVersionId(master.effectiveVersionId(mo.getProductId()));
        mo.setStatus(MoStatus.PLANNED);
        mo.setCreatedBy(currentUser.usernameOrSystem());
        mo.setCreatedAt(basis.at());
        boolean approve = mo.getMoType() == MoType.OEM && OemOrderRule.needsApproval(pieces(fg, mo.getPlannedQty()), rules.current().getOemApproveQty());
        if (approve) {
            mo.setApprovalStatus(PoApproval.PENDING);
            mo.setApprovalReason(APPROVAL_REASON);
        }
        // 有生效的加工费协议价就带入，也是以后往上改价的基准
        com.cosmetic.scm.sourcing.SupplierPrice fee = mo.getMoType() == MoType.OWN ? null
                : supplierPrices.findBySupplierIdAndItemIdAndActiveTrueOrderByValidFromDescIdDesc(factory.getId(), fg.getId()).stream()
                        .filter(p -> p.isEffectiveOn(today)).findFirst().orElse(null);
        if (fee != null) {
            mo.setProcessingUnitFee(fee.getUnitPrice());
            mo.setProcessingBaseFee(fee.getUnitPrice());
            mo.setProcessingTaxRate(fee.getTaxRate());
        }
        orders.save(mo);
        if (fee != null) {
            audit.logMoney("带入加工费协议价", mo.getMoNo(), factory.getName() + " · " + fg.getName() + "，单位加工费 " + plain(fee.getUnitPrice()) + "（税率 " + plain(fee.getTaxRate()) + "%）");
        }
        audit.log(mo.getMoType() == MoType.OWN ? "新建自产工单" : "新建委托单", mo.getMoNo(),
                fg.getName() + " × " + plain(req.plannedQty()) + (stage == MoStage.WHOLE ? "" : " " + fg.getUnit() + "（" + stage.getLabel() + "）") + "，" + factory.getName() + basis.note() + filingNote + (approve ? "，" + APPROVAL_REASON + "，待审批" : "")
                        + (reminders.isEmpty() ? "" : "。下单时提醒：" + String.join("；", reminders)));
        return toView(mo, lookup.itemMap(), lookup.partnerMap());
    }

    /** 下单、加量和审批时都核对的前提，action 写进提示里。返回写进审计的备案说明。 */
    String requireOrderable(Partner factory, Item made, MoStage stage, String action) {
        LocalDate today = time.today();
        // 半成品没有自己的配方、备案和类别，都看它所属的成品
        Item fg = product(made);
        if (!made.isActive()) {
            throw new BizException(made.getName() + " 已停用，不能" + action);
        }
        requireUsable(factory, today, action.equals("下生产单") ? "下单" : action);
        if (master.bomLines(fg.getId()).isEmpty()) {
            throw new BizException(fg.getName() + " 没有生效配方，不能" + action + "。首版配方录入后要质量安全负责人签批才生效");
        }
        // 特殊化妆品注册后方可生产（化妆品监督管理条例第十七条），没有开关；普通化妆品没备案只在投产准备里提醒
        com.cosmetic.scm.plm.ProductRegistrations.requireProducible(filings, fg, today, action);
        // 生产方要在注册备案填报的生产企业里（注册备案资料管理规定第三十八条）：特殊化妆品拦住，普通化妆品上市放行才拦
        String filingNote = com.cosmetic.scm.plm.FilingFactories.requireProducible(filings, filingFactories, fg, factory, today, action);
        // 召回停止生产（检查要点第 24 项）
        com.cosmetic.scm.recall.RecallStops.requireNone(recalls, items, made, action);
        // 评估后停止委托的受托厂（检查要点第 10 项）
        com.cosmetic.scm.oemsupervision.OemStops.requireNone(oemChanges, factory, action.equals("下生产单") ? "下委托单" : action);
        // 眼部护肤类、儿童护肤类产品：生产企业的许可项目要标注具备相应生产条件（检查要点委托生产版第 2 项）
        List<String> missingConditions = factory.missingConditionsFor(fg);
        if (!missingConditions.isEmpty()) {
            throw new BizException(com.cosmetic.scm.domain.rules.LicenseScope.message(factory.getName(), fg.getName(), missingConditions,
                    factory.getKind() == PartnerKind.OEM ? "委托生产" : "生产"));
        }
        return filingNote;
    }

    /** 注册备案、配方、合同看哪个成品：半成品看它所属的成品。 */
    private Item product(Item made) {
        return made.getBulkOfItemId() == null ? made : lookup.item(made.getBulkOfItemId());
    }

    /** 分段委托用哪个料体：选了半成品就是它，选成品的按产品找，几个规格共用主规格的。 */
    private Item bulkOf(Item chosen) {
        if (chosen.getItemType() == ItemType.SF) {
            return chosen;
        }
        return items.findByBulkOfItemIdOrderById(chosen.productItemId()).stream().filter(Item::isActive).findFirst()
                .orElseThrow(() -> new BizException(lookup.item(chosen.productItemId()).getName() + " 还没有登记半成品（料体），不能分段委托。请先在“主数据 → 物料”新增一个半成品，选好所属成品和使用期限"));
    }

    /** 审批线按成品件数设，配制料体的按能灌多少件折算。 */
    BigDecimal pieces(Item made, BigDecimal qty) {
        return made.getItemType() != ItemType.SF ? qty
                : com.cosmetic.scm.domain.rules.BulkRule.pieces(qty, product(made).getNetG(), com.cosmetic.scm.domain.rules.BulkRule.grams(made.getUnit()).orElseThrow());
    }

    private record ContractBasis(String note, LocalDateTime at) {
    }

    private ContractBasis contractBasis(Partner factory, Item made, MoStage stage, String action) {
        Item fg = product(made);
        LocalDate today = time.today();
        // 委托生产合同（检查要点第 8 项）：按下单这一刻核对，默认只在审计和总览里提醒。
        // 先锁住候选合同（共享锁，和终止互斥），锁到以后再取下单时间，按整秒记，和事后读库的判断一致
        String contractNote = "";
        LocalDateTime now;
        if (factory.getKind() == PartnerKind.OEM) {
            List<com.cosmetic.scm.oemcontract.OemContract> candidates = com.cosmetic.scm.oemcontract.OemContractTerms.lockCandidates(oemContracts,
                    factory.getId(), fg.getId(), today);
            now = com.cosmetic.scm.oemcontract.OemContractTerms.stamp(time.now());
            var cover = com.cosmetic.scm.domain.rules.ContractCoverage.covering(
                    com.cosmetic.scm.oemcontract.OemContractTerms.terms(candidates, oemContractProducts), factory.getId(), fg.getId(), stage, now);
            if (cover.isPresent()) {
                contractNote = "，依据合同 " + cover.get().contractNo();
            } else if (requireContract || qmsPolicies.enabled("OEM_REQUIRE_CONTRACT")) {
                throw new BizException(factory.getName() + " 没有覆盖 " + fg.getName() + (stage == MoStage.WHOLE ? "" : "（" + stage.getLabel() + "）") + " 的有效委托生产合同，不能" + action + "。请先在“委托合同”登记合同并签批");
            } else {
                contractNote = "，没有有效的委托生产合同";
            }
        } else {
            now = time.now();
        }
        return new ContractBasis(contractNote, now);
    }

    /** 加量等于又下了一部分单：现在也要有有效的合同，规则和开关同下单。返回写进审计的说明。 */
    String contractNote(Partner factory, Item made, MoStage stage, String action) {
        return contractBasis(factory, made, stage, action).note();
    }

    /** 生产方要在合格名录内、许可证没过期：下单和首次发料都核对。 */
    private static void requireUsable(Partner factory, LocalDate today, String action) {
        if (!factory.isQualified()) {
            throw new BizException(factory.getName() + " 不在合格名录内，不能" + action);
        }
        if (factory.licenseExpired(today)) {
            throw new BizException(factory.getName() + " 的生产许可证已于 " + factory.getLicenseExpiry() + " 过期，不能" + action);
        }
    }

    /** 开关打开时：品牌供料的物料都要有现行质量标准，受托厂确认过这一版，否则不能发料。 */
    private void requireSpecAcks(MfgOrder mo, List<Requirement> reqs) {
        List<Long> brand = reqs.stream().filter(r -> r.mode() == SupplyMode.BRAND).map(r -> r.item().getId()).distinct().toList();
        Map<Long, com.cosmetic.scm.domain.rules.SupplySpecRule.State> gaps = com.cosmetic.scm.oemsupply.SuppliedMaterials.unconfirmed(mo.getFactoryId(), brand,
                qualitySpecs, oemSpecAcks);
        if (gaps.isEmpty()) {
            return;
        }
        String list = gaps.entrySet().stream().map(e -> lookup.item(e.getKey()).getName() + switch (e.getValue()) {
            case NO_SPEC -> " 没有生效的质量标准";
            case OUTDATED -> " 受托厂确认的是旧版";
            default -> " 受托厂还没确认验收标准";
        }).collect(java.util.stream.Collectors.joining("；"));
        throw new BizException("已开启“受托厂确认验收标准后才能发料”，" + mo.getMoNo() + " 还不能发料：" + list + "。请在“质量标准 → 提供给受托厂”处理");
    }

    /** 品牌供料部分按 FEFO 从自有仓发料；若委外厂配置了寄存仓，则同步入寄存仓形成委外寄售料账。任何一种物料不足，整单不发。 */
    @Transactional
    public MoView issue(Long moId) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() != MoStatus.PLANNED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，不能发料");
        }
        if (mo.getApprovalStatus() == PoApproval.PENDING) {
            throw new BizException(mo.getMoNo() + " 还没有审批，批准后才能发料");
        }
        requireNoDispute(mo, "发料");
        com.cosmetic.scm.recall.RecallStops.requireNone(recalls, items, lookup.item(mo.getFgItemId()), "发料");
        com.cosmetic.scm.oemsupervision.OemStops.requireNone(oemChanges, lookup.partner(mo.getFactoryId()), "发料");
        // 下单以后许可证过期、被移出名录、注册证过期的，同样不能开始生产
        requireUsable(lookup.partner(mo.getFactoryId()), time.today(), "发料");
        mes.requireRouting(mo);
        com.cosmetic.scm.plm.ProductRegistrations.requireProducible(filings, lookup.item(mo.getProductId()), time.today(), "发料");
        String filingNote = com.cosmetic.scm.plm.FilingFactories.requireProducible(filings, filingFactories, lookup.item(mo.getProductId()), lookup.partner(mo.getFactoryId()), time.today(), "发料");
        // 首次生产前的一致性审核（主体责任规定第十七条）：不一致的不能发料，没有有效审核的默认只写进审计和总览
        String consistencyNote = consistency.requireForIssue(lookup.item(mo.getProductId()), lookup.partner(mo.getFactoryId()), mo.getMoNo());
        List<Requirement> reqs = requirements(mo);
        if ((requireSpecAck || qmsPolicies.enabled("OEM_REQUIRE_SPEC_ACK")) && mo.getMoType() == MoType.OEM && !mo.rework()) {
            requireSpecAcks(mo, reqs);
        }
        List<Long> own = ownWarehouseIds();
        List<String> shortages = new ArrayList<>();
        Map<Requirement, Supply> plan = new LinkedHashMap<>();
        Warehouse oemWh = consignmentWarehouse(mo);
        for (Requirement r : reqs) {
            if (r.mode() != SupplyMode.BRAND) {
                continue;
            }
            Supply a = supply(mo, r, r.qty(), own, oemWh, true);
            if (a.shortQty().signum() > 0) {
                shortages.add(r.item().getName() + " 缺 " + plain(a.shortQty()) + " " + r.item().getUnit());
            }
            plan.put(r, a);
        }
        if (!shortages.isEmpty()) {
            throw new BizException((mo.rework() ? "不合格成品的库存不足，无法发料：" : "已放行库存不足，无法发料：") + String.join("；", shortages));
        }
        LocalDateTime now = time.now();
        List<String> detail = new ArrayList<>();
        plan.forEach((r, a) -> detail.addAll(ship(mo, r.item().getId(), a, oemWh == null ? null : oemWh.getId(), "INITIAL", null, now)));
        if (oemWh != null && !detail.isEmpty()) {
            mo.setOemWarehouseId(oemWh.getId());
        }
        mo.setShelfFrom(shelfFrom(mo));
        mo.setStatus(MoStatus.ISSUED);
        mo.setIssuedAt(now);
        orders.save(mo);
        mes.createRecord(mo);
        String oemNote = (oemWh != null && !detail.isEmpty()) ? "（入 " + oemWh.getName() + "）" : "";
        audit.log("生产发料", mo.getMoNo(), (detail.isEmpty() ? "无品牌供料物料" : String.join("，", detail)) + oemNote + consistencyNote + filingNote);
        return toView(mo, lookup.itemMap(), lookup.partnerMap());
    }

    /** 生产补料（超耗领料）：已发料工单按 FEFO 追加领用品牌供料，自动计入寄售仓与完工谱系。 */
    @Transactional
    public MoDetail supplement(Long moId, SupplementReq req) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，只有已发料工单才能补料");
        }
        com.cosmetic.scm.recall.RecallStops.requireNone(recalls, items, lookup.item(mo.getFgItemId()), "补料");
        mes.requireNotCleared(mo, "补料");
        if (mo.rework() && req.itemId().equals(mo.getFgItemId())) {
            throw new BizException("返工的数量按返工单批准的来，不能补；还有要返工的，另外下返工单");
        }
        // 返工要换的包材等，从成品配方里的品牌供料选
        Requirement matched = (mo.rework() ? formulaRequirements(mo) : requirements(mo)).stream()
                .filter(r -> r.mode() == SupplyMode.BRAND && r.item().getId().equals(req.itemId()))
                .findFirst()
                .orElseThrow(() -> new BizException("该物料不在本生产单的品牌供料 BOM 清单中，不能补料"));
        // 首次发料已确定库存路径。没有寄存仓的旧工单按原路径补料，避免完工时重复核销。
        Warehouse oemWh = mo.getOemWarehouseId() == null ? null : lookup.warehouse(mo.getOemWarehouseId());
        Supply alloc = supply(mo, matched, req.qty(), ownWarehouseIds(), oemWh, true);
        if (alloc.shortQty().signum() > 0) {
            throw new BizException(matched.item().getName() + (oemWh == null ? " 自有仓" : " 自有仓和受托厂余料") + "已放行库存不足，缺 " + plain(alloc.shortQty()) + " " + matched.item().getUnit());
        }
        String reason = req.reason().trim();
        List<String> detail = ship(mo, req.itemId(), alloc, mo.getOemWarehouseId(), "SUPPLEMENT", reason, time.now());
        audit.log("生产补料", mo.getMoNo(), matched.item().getName() + "：" + String.join("，", detail), reason);
        return detail(moId);
    }

    /** 加量以后按新的计划数量补发差的品牌供料。已经净发够的物料不动；和首次发料一样，任何一种不足就整单不发。 */
    @Transactional
    public MoDetail topUp(Long moId) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，只有已发料的单子才能按新数量补发");
        }
        if (mo.rework()) {
            throw new BizException(mo.getMoNo() + " 是返工单，不能加量补发");
        }
        requireNoDispute(mo, "补发");
        com.cosmetic.scm.recall.RecallStops.requireNone(recalls, items, lookup.item(mo.getFgItemId()), "补发");
        mes.requireNotCleared(mo, "补发");
        com.cosmetic.scm.oemsupervision.OemStops.requireNone(oemChanges, lookup.partner(mo.getFactoryId()), "补发");
        // 损耗掉的要另外补料，不能当成这里已经发够
        Map<Long, BigDecimal> sent = new LinkedHashMap<>();
        issues.findByMoIdOrderByIdAsc(moId).stream().filter(i -> !USE.equals(i.getIssueType()))
                .forEach(i -> sent.merge(i.getItemId(), i.getQty(), BigDecimal::add));
        Warehouse oemWh = mo.getOemWarehouseId() == null ? null : lookup.warehouse(mo.getOemWarehouseId());
        Map<Requirement, Supply> plan = new LinkedHashMap<>();
        List<String> shortages = new ArrayList<>();
        for (Requirement r : requirements(mo)) {
            BigDecimal gap = r.qty().subtract(sent.getOrDefault(r.item().getId(), BigDecimal.ZERO));
            if (r.mode() != SupplyMode.BRAND || gap.signum() <= 0) {
                continue;
            }
            Supply a = supply(mo, r, gap, ownWarehouseIds(), oemWh, true);
            if (a.shortQty().signum() > 0) {
                shortages.add(r.item().getName() + " 缺 " + plain(a.shortQty()) + " " + r.item().getUnit());
            }
            plan.put(r, a);
        }
        if (plan.isEmpty()) {
            throw new BizException(mo.getMoNo() + " 的品牌供料已经按现在的计划数量发够，不用补发");
        }
        if (!shortages.isEmpty()) {
            throw new BizException("已放行库存不足，无法补发：" + String.join("；", shortages));
        }
        LocalDateTime now = time.now();
        List<String> detail = new ArrayList<>();
        String reason = "计划数量改为 " + plain(mo.getPlannedQty());
        plan.forEach((r, a) -> detail.addAll(ship(mo, r.item().getId(), a, mo.getOemWarehouseId(), "CHANGE", reason, now)));
        audit.log("按新数量补发", mo.getMoNo(), String.join("，", detail), reason);
        return detail(moId);
    }

    /**
     * 生产余料退库：将已发料工单未用完的指定批次退回原自有仓（委外单同步核减寄存仓）。
     * 自产的只是申请，料开过封、在车间放过，质量部门确认以后才回到可用库存（{@link MaterialReturnService}）。
     */
    @Transactional
    public MoDetail returnMaterial(Long moId, ReturnMaterialReq req) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，只有已发料工单才能余料退库");
        }
        List<MfgIssue> list = issues.findByMoIdOrderByIdAsc(moId);
        BigDecimal netIssued = BigDecimal.ZERO;
        Long itemId = null;
        for (MfgIssue i : list) {
            if (i.getBatchId().equals(req.batchId()) && i.getWarehouseId().equals(req.warehouseId())) {
                netIssued = netIssued.add(i.getQty());
                itemId = i.getItemId();
            }
        }
        if (itemId == null || netIssued.signum() <= 0) {
            throw new BizException("该批次在该仓库没有可退余料");
        }
        if (req.qty().compareTo(netIssued) > 0) {
            throw new BizException("退库数量不能超过该批次的净发料量 " + plain(netIssued));
        }
        Batch b = inventory.batch(req.batchId());
        String reason = req.reason().trim();
        if (mo.getMoType() == MoType.OWN) {
            requestReturn(mo, b, req.warehouseId(), itemId, req.qty(), netIssued, reason);
            return detail(moId);
        }
        // 用留厂余料发的料本来就没离开过受托厂，退回也还是留厂余料；要运回来的在“受托厂物料”里退回自有仓
        if (Boolean.TRUE.equals(req.keepAtFactory()) || req.warehouseId().equals(mo.getOemWarehouseId())) {
            keepAtFactory(mo, b, req.qty(), reason, req.warehouseId());
            audit.log("余料留在受托厂", mo.getMoNo(), lookup.item(itemId).getName() + " " + b.getBatchNo() + "×" + plain(req.qty())
                    + " 留在 " + lookup.warehouse(mo.getOemWarehouseId()).getName() + "，可以给下一张单用", reason);
            return detail(moId);
        }
        if (mo.getOemWarehouseId() != null) {
            takeFromConsignment(mo, b, req.qty(), TxnType.ISSUE_BACK);
        }
        backToStock(mo, b, req.warehouseId(), itemId, req.qty(), reason);
        audit.log("生产余料退库", mo.getMoNo(),
                lookup.item(itemId).getName() + " " + b.getBatchNo() + "×" + plain(req.qty()) + " 退回 " + lookup.warehouse(req.warehouseId()).getName(), reason);
        return detail(moId);
    }

    /** 退回原来的仓库，并从单子上减掉。 */
    void backToStock(MfgOrder mo, Batch b, Long warehouseId, Long itemId, BigDecimal qty, String reason) {
        inventory.change(b, warehouseId, qty, TxnType.ISSUE_BACK, mo.getMoNo());
        MfgIssue ret = new MfgIssue();
        ret.setMoId(mo.getId());
        ret.setBatchId(b.getId());
        ret.setWarehouseId(warehouseId);
        ret.setItemId(itemId);
        ret.setQty(qty.negate());
        ret.setIssueType("RETURN");
        ret.setReason(reason);
        ret.setCreatedBy(currentUser.usernameOrSystem());
        ret.setCreatedAt(time.now());
        issues.save(ret);
    }

    private void requestReturn(MfgOrder mo, Batch b, Long warehouseId, Long itemId, BigDecimal qty, BigDecimal netIssued, String reason) {
        mes.requireNotCleared(mo, "退库");
        BigDecimal waiting = returns.findByMoIdAndStatus(mo.getId(), MaterialReturnStatus.PENDING).stream()
                .filter(x -> x.getBatchId().equals(b.getId()) && x.getWarehouseId().equals(warehouseId))
                .map(MaterialReturn::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (qty.add(waiting).compareTo(netIssued) > 0) {
            throw new BizException("批次 " + b.getBatchNo() + " 净发料 " + plain(netIssued) + "，已申请退 " + plain(waiting) + "，还能退 " + plain(netIssued.subtract(waiting)));
        }
        MaterialReturn x = new MaterialReturn();
        x.setMoId(mo.getId());
        x.setBatchId(b.getId());
        x.setWarehouseId(warehouseId);
        x.setItemId(itemId);
        x.setQty(qty);
        x.setReason(reason);
        x.setStatus(MaterialReturnStatus.PENDING);
        x.setRequestedBy(currentUser.usernameOrSystem());
        x.setRequestedAt(time.now());
        returns.save(x);
        audit.log("申请余料退库", mo.getMoNo(), lookup.item(itemId).getName() + " " + b.getBatchNo() + "×" + plain(qty) + "，等质量部门确认", reason);
    }

    /**
     * 取消：未发料的直接取消；已发料的把物料退回原批次原仓库，前提是还没有开工。
     * 开了工的不能取消，那已经是生产事实，要走偏差处理。取消后单据和审计都保留。
     */
    @Transactional
    public MoView cancel(Long moId, CancelReq req) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() != MoStatus.PLANNED && mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前为" + mo.getStatus().getLabel() + "，不能取消");
        }
        if (mo.partlyDone()) {
            throw new BizException(mo.getMoNo() + " 已经有完工入库的批次，不能取消。不再生产的，走“结束委托单”");
        }
        String returned = "";
        if (mo.getStatus() == MoStatus.ISSUED) {
            if (mes.started(moId)) {
                throw new BizException(mo.getMoNo() + " 的批生产记录已开始填写，不能取消；异常情况请登记偏差");
            }
            if (mo.getMoType() == MoType.OEM) {
                if (oemReports.findFirstByMoIdAndStatus(moId, OemReportStatus.SUBMITTED).isPresent()) {
                    throw new BizException("受托厂已申报完工，请先退回申报再取消");
                }
                boolean producing = oemProgress.findByMoIdInOrderByIdAsc(List.of(moId)).stream()
                        .anyMatch(p -> p.getStage() == OemStage.PRODUCING || p.getStage() == OemStage.TESTING);
                if (producing) {
                    throw new BizException("受托厂已回传生产中，不能取消；异常情况请登记偏差");
                }
            }
            requireReceiptsSettled(mo, "取消");
            List<String> detail = new ArrayList<>();
            List<MfgIssue> issued = issues.findByMoIdOrderByIdAsc(moId);
            Map<String, BigDecimal> netByKey = new LinkedHashMap<>();
            Map<String, MfgIssue> sampleByKey = new LinkedHashMap<>();
            for (MfgIssue i : issued) {
                String key = i.getBatchId() + "-" + i.getWarehouseId();
                netByKey.merge(key, i.getQty(), BigDecimal::add);
                sampleByKey.putIfAbsent(key, i);
            }
            for (Map.Entry<String, BigDecimal> e : netByKey.entrySet()) {
                if (e.getValue().signum() <= 0) {
                    continue;
                }
                MfgIssue s = sampleByKey.get(e.getKey());
                Batch b = inventory.batch(s.getBatchId());
                if (s.getWarehouseId().equals(mo.getOemWarehouseId())) {
                    // 用的是留厂余料：没离开过受托厂，单子取消后还是留厂余料
                    detail.add(b.getBatchNo() + "×" + plain(e.getValue()) + "（仍在受托厂）");
                    continue;
                }
                if (mo.getOemWarehouseId() != null) {
                    takeFromConsignment(mo, b, e.getValue(), TxnType.ISSUE_BACK);
                }
                inventory.change(b, s.getWarehouseId(), e.getValue(), TxnType.ISSUE_BACK, mo.getMoNo());
                detail.add(b.getBatchNo() + "×" + plain(e.getValue()));
            }
            // 退回后这张单没有用料，追溯不能再显示这些批次流向了它；库存流水和审计里仍有记录
            issues.deleteAll(issued);
            returned = detail.isEmpty() ? "" : "，物料退回：" + String.join("，", detail);
        }
        mo.setStatus(MoStatus.CANCELLED);
        mo.setCancelReason(req.reason().trim());
        mo.setCancelledBy(currentUser.usernameOrSystem());
        mo.setCancelledAt(time.now());
        orders.save(mo);
        returns.findByMoIdAndStatus(mo.getId(), MaterialReturnStatus.PENDING).forEach(x -> {
            x.setStatus(MaterialReturnStatus.CLOSED);
            x.setDecideNote("生产单已取消，物料全部退回");
            returns.save(x);
        });
        closeFeeChange(mo, "生产单已取消");
        closeChange(mo, "生产单已取消");
        audit.log("取消生产单", mo.getMoNo(), lookup.item(mo.getFgItemId()).getName() + " × " + plain(mo.getPlannedQty()) + returned, mo.getCancelReason());
        return toView(mo, lookup.itemMap(), lookup.partnerMap());
    }

    /**
     * 完工入库：生成成品批次（待上市放行），记录批次谱系；委外单同步核销寄存仓寄售料账。
     * 委托单可以分几批完工：还有后续批次的，只核销这一批用掉的料，单子仍是已发料；最后一批核销剩下的全部净发料。
     */
    @Transactional
    public MoView complete(Long moId, CompleteReq req) {
        MfgOrder mo = lock(moId);
        if (mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException(mo.getMoNo() + " 当前状态为" + mo.getStatus().getLabel() + "，不能完工入库");
        }
        LocalDate today = time.today();
        Partner factory = lookup.partner(mo.getFactoryId());
        boolean more = Boolean.TRUE.equals(req.moreBatches());
        if (more && mo.getMoType() != MoType.OEM) {
            throw new BizException("自产工单的批生产记录按整张单填写，不能分批完工；要分批的请分开下单");
        }
        boolean ownMade = mo.getMoType() == MoType.OWN;
        if (ownMade) {
            com.cosmetic.scm.recall.RecallStops.requireNone(recalls, items, lookup.item(mo.getFgItemId()), "完工入库");
        }
        requireNoPendingChange(mo);
        List<MoOutput> before = outputs.findByMoIdOrderBySeqNo(mo.getId());
        List<String> recordGaps = mes.missing(mo.getId());
        if (!recordGaps.isEmpty()) {
            throw new BizException("批生产记录未完成，不能入库：" + String.join("；", recordGaps));
        }
        if (mo.getMoType() == MoType.OEM && !req.oemReleased()) {
            throw new BizException("委托生产须在受托厂完成出厂放行后才能入库");
        }
        requireReceiptsSettled(mo, "完工");
        Warehouse wh = lookup.warehouse(req.warehouseId());
        boolean whOk = wh.getKind() == WarehouseKind.OWN
                || (wh.getKind() == WarehouseKind.OEM && factory.getId().equals(wh.getPartnerId()));
        if (!whOk) {
            throw new BizException("成品只能入自有仓，或该受托厂的寄存仓");
        }
        MesService.StepDates made = mes.stepDates(mo.getId());
        LocalDate mfg = req.mfgDate() == null ? BatchRecordRule.defaultMfgDate(made.first(), today) : req.mfgDate();
        if (mfg.isAfter(today)) {
            throw new BizException("生产日期不能晚于今天");
        }
        List<Requirement> reqs = requirements(mo);
        List<ExtLots.Lot> extLots = req.extMaterials() == null ? List.of()
                : req.extMaterials().stream().map(x -> new ExtLots.Lot(x.itemId(), x.extBatchNo(), x.qty())).toList();
        ExtLots.problem(extLots, factorySupplied(reqs), !mo.rework()).ifPresent(m -> {
            throw new BizException(m);
        });
        List<LeftoverReq> leftovers = req.leftovers() == null ? List.of() : req.leftovers();
        List<LeftoverReq> used = req.used() == null ? List.of() : req.used();
        requireBatchMaterials(mo, more, leftovers, used);
        OemReport report = oemReports.findFirstByMoIdAndStatus(mo.getId(), OemReportStatus.SUBMITTED).orElse(null);
        String mfgDateNote = blankToNull(req.mfgDateNote());
        if (mfgDateNote == null && report != null && mfg.equals(report.getMfgDate())) {
            mfgDateNote = report.getMfgDateNote();
        }
        if (mfgDateNote == null) {
            BatchRecordRule.mfgDateProblem(mfg, made.first(), made.last()).ifPresent(p -> {
                throw new BizException(p + "。有效期从生产日期算，请核对；日期没错的填写说明");
            });
        }
        requireDateNote(mo, mfg, mfgDateNote);
        // 受托厂申报的和这里登记的不一致，要写原因并留在申报记录上，否则事后说不清以哪个为准
        String diffNote = blankToNull(req.diffNote());
        List<String> diffs = List.of();
        String reportNote = "";
        if (report != null) {
            diffs = ReportDiff.between(new ReportDiff.Facts(report.getActualQty(), report.getMfgDate(), report.getExtBatchNo(),
                            oemReportMaterials.findByReportIdIn(List.of(report.getId())).stream()
                                    .map(m -> new ExtLots.Lot(m.getItemId(), m.getExtBatchNo(), m.getQty())).toList(),
                            reported(report, com.cosmetic.scm.oemportal.OemReportLeftover.LEFT), report.isMoreBatches(),
                            reported(report, com.cosmetic.scm.oemportal.OemReportLeftover.USED)),
                    new ReportDiff.Facts(req.actualQty(), mfg, req.extBatchNo(), extLots, byBatchNo(leftovers), more, byBatchNo(used)),
                    reqs.stream().collect(Collectors.toMap(r -> r.item().getId(), r -> r.item().getName(), (a, b) -> a)));
            if (!diffs.isEmpty() && diffNote == null) {
                throw new BizException("登记内容和受托厂申报不一致：" + String.join("；", diffs) + "。请核对，确实要按现在的登记入库的，写明原因");
            }
        } else if (mo.getMoType() == MoType.OEM) {
            reportNote = requireReportAgain(mo, factory);
        }

        BigDecimal received = req.receivedQty() == null ? req.actualQty() : req.receivedQty();
        String receivedNote = blankToNull(req.receivedNote());
        if (received.signum() <= 0 || received.compareTo(req.actualQty()) > 0) {
            throw new BizException("入库数量必须大于 0 且不能超过实际产量，请核对实收数量");
        }
        if (received.compareTo(req.actualQty()) != 0 && receivedNote == null) {
            throw new BizException("入库数量与实际产量不一致，请填写差额去向（例如受托厂留样 6）");
        }

        BigDecimal total = before.stream().map(MoOutput::getActualQty).reduce(req.actualQty(), BigDecimal::add);
        String balanceNote = blankToNull(req.balanceNote());
        Optional<String> outOfBalance = yieldProblem(total, mo.getPlannedQty(), more, before.isEmpty());
        if (outOfBalance.isPresent() && balanceNote == null) {
            throw new BizException(outOfBalance.get() + "，请填写物料平衡说明");
        }

        // 没用完的先从这张单上减掉，留在寄存仓；下面的理论用量核对、核销和谱系都按减掉以后的净发料算
        for (LeftoverReq l : leftovers) {
            keepAtFactory(mo, inventory.batch(l.batchId()), l.qty(), "完工余料", null);
        }
        List<MfgIssue> rows = issues.findByMoIdOrderByIdAsc(mo.getId());
        Map<Long, Used> byBatch = more ? usedNow(rows, used) : usedUp(rows);
        requireBulkInTime(mo, byBatch.values(), mfg);
        List<String> shortUse = requireMaterialUsed(reqs, byBatch.values(), req.actualQty(), more);
        if (!shortUse.isEmpty() && balanceNote == null) {
            throw new BizException((more ? "这一批的用料" : "净发料") + "少于理论用量的 95%：" + String.join("；", shortUse)
                    + (more ? "。请核对用料数量，确实少用的填写物料平衡说明" : "。漏登的先补料，确实少用的填写物料平衡说明"));
        }

        Item fg = lookup.item(mo.getFgItemId());
        String prefix = factory.getBatchPrefix() == null || factory.getBatchPrefix().isBlank()
                ? factory.getCode() : factory.getBatchPrefix();
        String batchNo = docNo.next(prefix, today);
        // 返工不能让产品变新：生产日期和有效期沿用原批次，返工日期另外记
        Batch source = mo.rework() ? inventory.batch(mo.getReworkOfBatchId()) : null;
        // 料体按天算使用期限，和物料一样由质量部检验放行后才能发去灌装；成品等上市放行
        // 灌装的生产日期是灌装日期，有效期按这张单发料时的规则，从料体配制日期或灌装日期算
        LocalDate shelfStart = shelfFrom(mo) != com.cosmetic.scm.domain.ShelfFrom.BULK ? mfg
                : com.cosmetic.scm.domain.rules.BulkRule.shelfStart(mfg, bulkUsed(mo, byBatch.values()).stream().map(Batch::getMfgDate).toList());
        LocalDate exp = source != null ? source.getExpDate() : mo.bulk() ? com.cosmetic.scm.domain.rules.BulkRule.useBy(mfg, fg.getShelfDays()) : ShelfLife.expiryFrom(shelfStart, fg.getShelfMonths());
        Batch out = inventory.createBatch(batchNo, fg, source == null ? mfg : source.getMfgDate(), exp,
                mo.bulk() ? BatchStatus.QUARANTINE : BatchStatus.PENDING_RELEASE, SourceType.MO, mo.getMoNo(), factory.getId(),
                blankToNull(req.extBatchNo()), received);
        out.setOemReleased(mo.getMoType() == MoType.OEM);
        batches.save(out);
        inventory.change(out, wh.getId(), received, TxnType.PRODUCE, mo.getMoNo());

        int seq = before.size() + 1;
        for (Used u : byBatch.values()) {
            if (u.qty().signum() <= 0) {
                continue;
            }
            if (mo.getOemWarehouseId() != null) {
                takeFromConsignment(mo, inventory.batch(u.batchId()), u.qty(), TxnType.ISSUE);
            }
            if (more) {
                takeOffOrder(mo, left(mo).stream().filter(l -> l.row().getBatchId().equals(u.batchId())).toList(), u.qty(), USE, "第 " + seq + " 批 " + batchNo);
            }
            BatchGenealogy g = new BatchGenealogy();
            g.setChildBatchId(out.getId());
            g.setParentBatchId(u.batchId());
            g.setItemId(u.itemId());
            g.setQty(u.qty());
            g.setSupplyMode(SupplyMode.BRAND);
            genealogy.save(g);
        }
        // 一种代采物料用了几个批号就写几行，按任何一个批号都能追溯到这批成品
        for (ExtLots.Lot x : extLots) {
            BatchGenealogy g = new BatchGenealogy();
            g.setChildBatchId(out.getId());
            g.setItemId(x.itemId());
            g.setQty(x.qty());
            g.setExtBatchNo(x.extBatchNo().trim());
            g.setSupplyMode(SupplyMode.OEM);
            genealogy.save(g);
        }

        MoOutput o = new MoOutput();
        o.setMoId(mo.getId());
        o.setSeqNo(seq);
        o.setBatchId(out.getId());
        o.setActualQty(req.actualQty());
        o.setReceivedQty(received);
        o.setReceivedNote(receivedNote);
        o.setMfgDateNote(mfgDateNote);
        o.setReworkDate(source == null ? null : mfg);
        o.setCreatedBy(currentUser.usernameOrSystem());
        o.setCreatedAt(time.now());
        outputs.save(o);

        // 单子上记各批合计，逐批的在 mo_output
        mo.setOutBatchId(out.getId());
        mo.setActualQty(total);
        mo.setReceivedQty(before.stream().map(MoOutput::getReceivedQty).reduce(received, BigDecimal::add));
        mo.setReceivedNote(receivedNote);
        mo.setMfgDateNote(mfgDateNote);
        mo.setBalanceNote(balanceNote);
        if (!more) {
            mo.setStatus(MoStatus.COMPLETED);
            mo.setCompletedAt(o.getCreatedAt());
        }
        orders.save(mo);
        // 自产的产量超出限度自动转偏差；委托生产的由受托厂按自己的体系调查，这里只留说明
        String yieldDeviation = ownMade && outOfBalance.isPresent() ? mes.raiseYieldDeviation(mo, outOfBalance.get(), balanceNote) : null;
        // 生产过程中的偏差此时才有批次可挂：重大偏差没关闭，这批不能上市放行。已经挂到前面批次的不改，放行时按整张单核对
        deviations.findByMoId(mo.getId()).stream().filter(d -> d.getBatchId() == null).forEach(d -> {
            d.setBatchId(out.getId());
            deviations.save(d);
        });
        if (report != null) {
            report.setStatus(OemReportStatus.ACCEPTED);
            report.setBatchId(out.getId());
            report.setReviewedBy(currentUser.usernameOrSystem());
            report.setReviewedAt(time.now());
            if (!diffs.isEmpty()) {
                String text = String.join("；", diffs);
                report.setAcceptDiff(text.length() > 1000 ? text.substring(0, 999) + "…" : text);
                report.setAcceptNote(diffNote);
                reportNote = "，和受托厂申报不一致：" + text + "（原因：" + diffNote + "）";
            }
            oemReports.save(report);
        }
        List<String> problems = com.cosmetic.scm.oemsupervision.OemStops.problems(oemChanges, factory, today);
        List<String> materialProblems = ownMade ? mes.materialProblems(mo.getId()) : List.of();
        audit.log("完工入库", batchNo, mo.getMoNo() + (source == null ? "" : "，由 " + source.getBatchNo() + " 返工，返工日期 " + mfg + "，生产日期和有效期沿用原批次") + (more || seq > 1 ? "，第 " + seq + " 批" + (more ? "（还有后续批次）" : "（最后一批）") : "")
                + "，实际产量 " + plain(req.actualQty()) + "（计划 " + plain(mo.getPlannedQty()) + (seq > 1 ? "，累计 " + plain(total) : "") + "），入库数量 " + plain(received) + "，入 " + wh.getName()
                + "，差额去向 " + (receivedNote == null ? "无" : receivedNote)
                + (shelfStart.equals(mfg) ? "" : "，有效期从料体配制日期 " + shelfStart + " 算")
                + (mfgDateNote == null ? "" : "，生产日期 " + mfg + " 的说明：" + mfgDateNote)
                + (yieldDeviation == null ? "" : "，产量超出限度，偏差 " + yieldDeviation)
                + (materialProblems.isEmpty() ? "" : "，物料提醒：" + String.join("；", materialProblems))
                + (leftovers.isEmpty() ? "" : "，余料留在受托厂 " + byBatchNo(leftovers).entrySet().stream()
                        .map(e -> e.getKey() + "×" + plain(e.getValue())).collect(Collectors.joining("、")))
                + unsignedNote(rows)
                + reportNote + (shortUse.isEmpty() ? "" : "，净发料偏少：" + String.join("；", shortUse))
                + (problems.isEmpty() ? "" : "，生产方提醒：" + String.join("；", problems)),
                balanceNote == null ? null : "物料平衡说明：" + balanceNote);
        return toView(mo, lookup.itemMap(), lookup.partnerMap());
    }

    /**
     * 结束委托单：分批完工后剩下的不做了。没用完的料要说清去向，有寄存仓的全部记成留厂余料，没有寄存仓的要先退库；
     * 已经用掉、报损的先登记损耗。差的产量写进说明。
     */
    @Transactional
    public MoDetail finish(Long moId, FinishReq req) {
        MfgOrder mo = lock(moId);
        if (!mo.partlyDone()) {
            throw new BizException(mo.getMoNo() + (mo.getStatus() == MoStatus.ISSUED ? " 还没有完工入库的批次，整批没做成的走“整批报废”，没开工的可以取消"
                    : " 当前状态为" + mo.getStatus().getLabel() + "，不用再结束"));
        }
        if (oemReports.findFirstByMoIdAndStatus(moId, OemReportStatus.SUBMITTED).isPresent()) {
            throw new BizException("受托厂又申报了一批完工，请先登记入库或退回申报，再结束委托单");
        }
        requireReceiptsSettled(mo, "结束");
        requireNoPendingChange(mo);
        List<String> kept = new ArrayList<>();
        List<Left> left = left(mo);
        if (!left.isEmpty() && mo.getOemWarehouseId() == null) {
            throw new BizException(mo.getMoNo() + " 还有没核销的料：" + left.stream().map(l -> inventory.batch(l.row().getBatchId()).getBatchNo() + "×" + plain(l.qty()))
                    .collect(Collectors.joining("、")) + "。这家受托厂没有寄存仓，请先做“余料退库”，再结束委托单");
        }
        Map<Long, BigDecimal> rest = left.stream().collect(Collectors.toMap(l -> l.row().getBatchId(), Left::qty, BigDecimal::add, LinkedHashMap::new));
        String note = req.note().trim();
        rest.forEach((batchId, qty) -> {
            Batch b = inventory.batch(batchId);
            keepAtFactory(mo, b, qty, "委托单提前结束", null);
            kept.add(b.getBatchNo() + "×" + plain(qty));
        });
        mo.setStatus(MoStatus.COMPLETED);
        mo.setCompletedAt(time.now());
        mo.setFinishNote(note);
        orders.save(mo);
        audit.log("结束委托单", mo.getMoNo(), "计划 " + plain(mo.getPlannedQty()) + "，累计完工 " + plain(mo.getActualQty()) + "，剩下的不再生产"
                + (kept.isEmpty() ? "" : "，余料留在受托厂 " + String.join("、", kept)), note);
        return detail(moId);
    }

    // ---------- 内部 ----------

    /** 一种物料从哪里发：先用受托厂手里的余料，不够的从自有仓发。 */
    private record Supply(List<FefoAllocator.Pick> atFactory, List<FefoAllocator.Pick> fromOwn, BigDecimal shortQty) {
        List<FefoAllocator.Pick> all() {
            return java.util.stream.Stream.concat(atFactory.stream(), fromOwn.stream()).toList();
        }
    }

    private Warehouse consignmentWarehouse(MfgOrder mo) {
        return mo.getMoType() == MoType.OEM
                ? warehouses.findFirstByKindAndPartnerIdOrderByIdAsc(WarehouseKind.OEM, mo.getFactoryId()).orElse(null)
                : null;
    }

    private Supply supply(MfgOrder mo, Requirement r, BigDecimal qty, List<Long> own, Warehouse oemWh, boolean forUpdate) {
        return mo.rework() && r.item().getId().equals(mo.getFgItemId()) ? reworkSupply(mo, qty, own, oemWh, forUpdate)
                : supply(r.item().getId(), qty, own, oemWh, forUpdate);
    }

    /** 返工单领的是指定的不合格批次：先用已经在受托厂寄存仓里的，再从自有仓发。退货隔离区的不用。 */
    private Supply reworkSupply(MfgOrder mo, BigDecimal qty, List<Long> own, Warehouse oemWh, boolean forUpdate) {
        Batch b = inventory.batch(mo.getReworkOfBatchId());
        List<FefoAllocator.Pick> atFactory = new ArrayList<>();
        List<FefoAllocator.Pick> fromOwn = new ArrayList<>();
        BigDecimal rest = qty;
        for (com.cosmetic.scm.inventory.Stock s : inventory.stockOfBatch(b.getId()).stream()
                .sorted(java.util.Comparator.comparing((com.cosmetic.scm.inventory.Stock x) -> own.contains(x.getWarehouseId()))
                        .thenComparing(com.cosmetic.scm.inventory.Stock::getWarehouseId)).toList()) {
            boolean here = oemWh != null && s.getWarehouseId().equals(oemWh.getId());
            if (!here && !own.contains(s.getWarehouseId())) {
                continue;
            }
            BigDecimal free = forUpdate ? inventory.lockedQty(b.getId(), s.getWarehouseId()) : s.getQty();
            if (here) {
                free = free.subtract(issues.heldInConsignment(b.getId(), oemWh.getId()).stream().map(MfgIssueRepository.Held::getQty).reduce(BigDecimal.ZERO, BigDecimal::add));
            }
            BigDecimal take = free.min(rest);
            if (take.signum() > 0) {
                (here ? atFactory : fromOwn).add(new FefoAllocator.Pick(b.getId(), b.getBatchNo(), s.getWarehouseId(), take, b.getExpDate()));
                rest = rest.subtract(take);
            }
        }
        return new Supply(atFactory, fromOwn, rest);
    }

    /** 发料时锁住批次再确认状态：正常的料要已放行，返工领的那批成品要还是不合格。 */
    private Batch lockForIssue(MfgOrder mo, Long batchId) {
        return inventory.lockInStatus(batchId, batchId.equals(mo.getReworkOfBatchId()) ? BatchStatus.REJECTED : BatchStatus.RELEASED);
    }

    private Supply supply(Long itemId, BigDecimal qty, List<Long> own, Warehouse oemWh, boolean forUpdate) {
        List<FefoAllocator.Pick> atFactory = List.of();
        BigDecimal rest = qty;
        if (oemWh != null) {
            FefoAllocator.Result left = inventory.allocateLeftover(itemId, qty, oemWh.getId(), forUpdate);
            atFactory = left.picks();
            rest = left.shortQty();
        }
        if (rest.signum() <= 0) {
            return new Supply(atFactory, List.of(), BigDecimal.ZERO);
        }
        FefoAllocator.Result a = forUpdate ? inventory.allocateForUpdate(itemId, rest, own, 0) : inventory.allocate(itemId, rest, own, 0);
        return new Supply(atFactory, a.picks(), a.shortQty());
    }

    /** 灌装单的成品有效期从哪天算：没发料的看现在的规则，发过料的按发料时记下的。不是灌装的、返工的为空。 */
    private com.cosmetic.scm.domain.ShelfFrom shelfFrom(MfgOrder mo) {
        return !mo.filling() || mo.rework() ? null : mo.getShelfFrom() != null ? mo.getShelfFrom() : rules.current().getFgShelfFrom();
    }

    /** 灌装单这一批用掉的料体批次；不是灌装的、返工的没有。 */
    private List<Batch> bulkUsed(MfgOrder mo, java.util.Collection<Used> used) {
        return !mo.filling() || mo.rework() ? List.of()
                : used.stream().filter(u -> u.itemId().equals(mo.getBulkItemId()) && u.qty().signum() > 0).map(u -> inventory.batch(u.batchId())).toList();
    }

    /** 灌装日期要在料体的使用期限内（GMP 第四十四条第二款：超过的按不合格品处理），没有开关。返工不重新灌装的不看。 */
    private void requireBulkInTime(MfgOrder mo, java.util.Collection<Used> used, LocalDate filled) {
        bulkUsed(mo, used).forEach(b -> com.cosmetic.scm.domain.rules.BulkRule.fillingProblem(b.getBatchNo(), filled, b.getMfgDate(), b.getExpDate()).ifPresent(p -> {
                    throw new BizException(p);
                }));
    }

    /**
     * 配方改过以后，按旧配方配制的料体不能灌进按新配方备案的成品。原料一样（只改了包材）的可以用；期初导入的料体没有配方记录，不核对。
     */
    private void requireSameBulkFormula(MfgOrder mo, Long itemId, List<FefoAllocator.Pick> picks) {
        if (!mo.filling() || !itemId.equals(mo.getBulkItemId()) || picks.isEmpty()) {
            return;
        }
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, BigDecimal> now = com.cosmetic.scm.master.MasterService.rawQty(productLines(mo), im);
        for (Long batchId : picks.stream().map(FefoAllocator.Pick::batchId).distinct().toList()) {
            Batch b = inventory.batch(batchId);
            MfgOrder made = b.getSourceType() != SourceType.MO ? null : orders.findByMoNo(b.getSourceNo()).orElse(null);
            if (made == null || made.getFormulaVersionId() == null) {
                continue;
            }
            List<com.cosmetic.scm.domain.rules.SpecFormula.Diff> diffs = com.cosmetic.scm.domain.rules.SpecFormula.diff(
                    com.cosmetic.scm.master.MasterService.rawQty(productLines(made), im), im.get(made.getProductId()).getNetG(), now, im.get(mo.getProductId()).getNetG());
            if (!diffs.isEmpty()) {
                throw new BizException("料体批次 " + b.getBatchNo() + " 是按旧配方配制的，和 " + im.get(mo.getProductId()).getName() + " 现在的配方不同（"
                        + diffs.stream().map(d -> im.get(d.itemId()).getName()).collect(Collectors.joining("、")) + "），不能灌装。请质量部门冻结这批料体再处理，用新配方的料体");
            }
        }
    }

    /** 发料并记明细。受托厂手里的余料库存不动，只记到这张单上；从自有仓发的转入寄存仓，等受托厂签收。 */
    private List<String> ship(MfgOrder mo, Long itemId, Supply supply, Long oemWarehouseId, String type, String reason, LocalDateTime now) {
        requireSameBulkFormula(mo, itemId, supply.all());
        List<String> detail = new ArrayList<>();
        for (FefoAllocator.Pick p : supply.atFactory()) {
            lockForIssue(mo, p.batchId());
            saveIssue(mo, p, itemId, type, reason, false, now);
            detail.add(p.batchNo() + "×" + plain(p.qty()) + "（受托厂余料）");
        }
        for (FefoAllocator.Pick p : supply.fromOwn()) {
            inventory.change(lockForIssue(mo, p.batchId()), p.warehouseId(), p.qty().negate(), TxnType.ISSUE, mo.getMoNo());
        }
        for (FefoAllocator.Pick p : supply.fromOwn()) {
            if (oemWarehouseId != null) {
                inventory.change(inventory.batch(p.batchId()), oemWarehouseId, p.qty(), TxnType.ISSUE, mo.getMoNo());
            }
            saveIssue(mo, p, itemId, type, reason, mo.getMoType() == MoType.OEM, now);
            detail.add(p.batchNo() + "×" + plain(p.qty()));
        }
        return detail;
    }

    private void saveIssue(MfgOrder mo, FefoAllocator.Pick p, Long itemId, String type, String reason, boolean needReceipt, LocalDateTime now) {
        MfgIssue i = new MfgIssue();
        i.setMoId(mo.getId());
        i.setBatchId(p.batchId());
        i.setWarehouseId(p.warehouseId());
        i.setItemId(itemId);
        i.setQty(p.qty());
        i.setIssueType(type);
        i.setReason(reason);
        i.setNeedReceipt(needReceipt);
        i.setCreatedBy(currentUser.usernameOrSystem());
        i.setCreatedAt(now);
        issues.save(i);
    }

    /** 一张单某个批次、某个发料仓还没核销的发料：row 是第一条明细。 */
    record Left(MfgIssue row, BigDecimal qty) {
    }

    /** 按批次和发料仓合计，减去退库、损耗和留厂的，只留还有剩的。 */
    List<Left> left(MfgOrder mo) {
        Map<String, Left> net = new LinkedHashMap<>();
        for (MfgIssue i : issues.findByMoIdOrderByIdAsc(mo.getId())) {
            net.merge(i.getBatchId() + "-" + i.getWarehouseId(), new Left(i, i.getQty()), (a, b) -> new Left(a.row(), a.qty().add(b.qty())));
        }
        return net.values().stream().filter(l -> l.qty().signum() > 0).toList();
    }

    /** 从单子上减掉一个批次的数量（损耗、留厂），记负数明细，按发料仓逐条抵。库存由调用方处理。 */
    void takeOffOrder(MfgOrder mo, List<Left> left, BigDecimal qty, String type, String reason) {
        BigDecimal rest = qty;
        for (Left l : left) {
            BigDecimal part = l.qty().min(rest);
            if (part.signum() <= 0) {
                break;
            }
            MfgIssue i = new MfgIssue();
            i.setMoId(mo.getId());
            i.setBatchId(l.row().getBatchId());
            i.setWarehouseId(l.row().getWarehouseId());
            i.setItemId(l.row().getItemId());
            i.setQty(part.negate());
            i.setIssueType(type);
            i.setReason(reason);
            i.setCreatedBy(currentUser.usernameOrSystem());
            i.setCreatedAt(time.now());
            issues.save(i);
            rest = rest.subtract(part);
        }
    }

    /** 余料留在受托厂：库存不动，不再记在这张单上，下一张单可以用。warehouseId 不为空时只减这个发料仓的。 */
    private void keepAtFactory(MfgOrder mo, Batch b, BigDecimal qty, String reason, Long warehouseId) {
        if (mo.getOemWarehouseId() == null) {
            throw new BizException(mo.getMoNo() + " 的料没有进受托厂寄存仓，不能留在厂里；没用完的走“余料退库”");
        }
        // 以前在库存作业里扣过的，账面会比各单合计少，要先补登损耗，否则留下的是账上没有的料
        BigDecimal onHand = inventory.lockedQty(b.getId(), mo.getOemWarehouseId());
        BigDecimal held = issues.heldInConsignment(b.getId(), mo.getOemWarehouseId()).stream().map(MfgIssueRepository.Held::getQty)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (onHand.compareTo(held) < 0) {
            throw new BizException("寄存仓里批次 " + b.getBatchNo() + " 只有 " + plain(onHand) + "，没完工的单子上记着 " + plain(held)
                    + "。差的 " + plain(held.subtract(onHand)) + " 请质量部门先在生产单明细里“登记损耗”");
        }
        takeOffOrder(mo, left(mo).stream().filter(l -> l.row().getBatchId().equals(b.getId())
                && (warehouseId == null || l.row().getWarehouseId().equals(warehouseId))).toList(), qty, KEEP, reason);
    }

    /** 分批完工填这一批用掉的，最后一批填留厂余料，两样不能混着填。受托厂申报和品牌方完工登记共用。 */
    private void requireBatchMaterials(MfgOrder mo, boolean more, List<LeftoverReq> leftovers, List<LeftoverReq> used) {
        if (more && !leftovers.isEmpty()) {
            throw new BizException("还有后续批次时不登记余料，剩下的料留给后面的批次；最后一批完工时再填余料");
        }
        if (!more && !used.isEmpty()) {
            throw new BizException("最后一批按剩下的净发料核销，不用填这一批用了多少；没用完的填留厂余料");
        }
        if (!leftovers.isEmpty() && mo.getOemWarehouseId() == null) {
            throw new BizException(mo.getMoNo() + " 的料没有进受托厂寄存仓，不能登记留厂余料；没用完的走“余料退库”");
        }
        requireOnOrder(mo, leftovers, "余料");
        requireOnOrder(mo, used, "用料");
    }

    /** 要是这张单发过的批次，数量不超过还没核销的净发料。 */
    private void requireOnOrder(MfgOrder mo, List<LeftoverReq> leftovers, String what) {
        if (leftovers.isEmpty()) {
            return;
        }
        Map<Long, BigDecimal> net = left(mo).stream().collect(Collectors.toMap(l -> l.row().getBatchId(), Left::qty, BigDecimal::add));
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (LeftoverReq l : leftovers) {
            BigDecimal max = net.get(l.batchId());
            if (max == null) {
                throw new BizException(what + "里有批次不是 " + mo.getMoNo() + " 发的料，请刷新后重新选择");
            }
            String no = inventory.batch(l.batchId()).getBatchNo();
            if (!seen.add(l.batchId())) {
                throw new BizException(what + "里批次 " + no + " 重复，请合并成一行");
            }
            if (l.qty().compareTo(max) > 0) {
                throw new BizException("批次 " + no + (mo.partlyDone() ? " 只剩 " : " 只发了 ") + plain(max) + "，" + what + "不能超过它");
            }
        }
    }

    /** 代工厂门户申报完工时用。 */
    @Transactional(readOnly = true)
    public void requireBatchMaterials(Long moId, boolean more, List<LeftoverReq> leftovers, List<LeftoverReq> used) {
        requireBatchMaterials(require(moId), more, leftovers, used);
    }

    private Map<String, BigDecimal> reported(OemReport report, String kind) {
        return byBatchNo(oemReportLeftovers.findByReportIdIn(List.of(report.getId())).stream().filter(l -> kind.equals(l.getKind()))
                .map(l -> new LeftoverReq(l.getBatchId(), l.getQty())).toList());
    }

    private Map<String, BigDecimal> byBatchNo(List<LeftoverReq> leftovers) {
        Map<String, BigDecimal> out = new java.util.TreeMap<>();
        leftovers.forEach(l -> out.merge(inventory.batch(l.batchId()).getBatchNo(), l.qty(), BigDecimal::add));
        return out;
    }

    /** 受托厂签收时报的差异没处理，寄存仓账面和实物对不上，这时完工或取消会把差的数量悄悄算掉。 */
    private void requireReceiptsSettled(MfgOrder mo, String action) {
        if (receipts.existsByMoIdAndHasProblemTrueAndResolvedAtIsNull(mo.getId())) {
            throw new BizException(mo.getMoNo() + " 有受托厂签收时报的差异还没处理，不能" + action + "。请质量部门先在“受托厂物料”里处理");
        }
    }

    private String unsignedNote(List<MfgIssue> rows) {
        List<Long> need = rows.stream().filter(MfgIssue::isNeedReceipt).map(MfgIssue::getId).toList();
        int missing = need.isEmpty() ? 0 : need.size() - receipts.findByIssueIdIn(need).size();
        return missing == 0 ? "" : "，有 " + missing + " 条发料受托厂没有签收";
    }

    /** 要工厂代采的物料：id 和名称，按配方行的顺序。 */
    private static Map<Long, String> factorySupplied(List<Requirement> reqs) {
        Map<Long, String> out = new LinkedHashMap<>();
        reqs.stream().filter(r -> r.mode() == SupplyMode.OEM).forEach(r -> out.put(r.item().getId(), r.item().getName()));
        return out;
    }

    /** 代工厂门户申报完工时用：这张单要工厂代采的物料。 */
    @Transactional(readOnly = true)
    public Map<Long, String> factorySupplied(Long moId) {
        return factorySupplied(requirements(require(moId)));
    }

    /** 生产日期早于发料日期：先生产后补登记发料的情况有，但要说明，否则批记录对不上。 */
    public static void requireDateNote(MfgOrder mo, LocalDate mfg, String note) {
        LocalDate issued = mo.getIssuedAt() == null ? null : mo.getIssuedAt().toLocalDate();
        if (issued != null && mfg != null && mfg.isBefore(issued) && (note == null || note.isBlank())) {
            throw new BizException("生产日期 " + mfg + " 早于发料日期 " + issued + "，请核对；日期没错的（例如发料是后来补登的），填写说明");
        }
    }

    /**
     * 申报被退回以后，有门户账号的受托厂要重新申报才能完工，否则退回没有意义；没有启用账号的按线下资料登记。
     * 返回写进审计的说明。
     */
    private String requireReportAgain(MfgOrder mo, Partner factory) {
        boolean returned = oemReports.findFirstByMoIdOrderByIdDesc(mo.getId())
                .filter(r -> r.getStatus() == OemReportStatus.RETURNED).isPresent();
        if (!returned) {
            return "";
        }
        if (!users.partnersWithEnabledPortalRole(com.cosmetic.scm.domain.Role.OEM_PORTAL, List.of(factory.getId())).isEmpty()) {
            throw new BizException(factory.getName() + " 的完工申报已退回，还没有重新申报。请等受托厂在门户重新申报后再登记完工");
        }
        return "，受托厂的申报已退回，门户账号没有启用，按线下资料登记";
    }

    /** 一批成品用掉的一个品牌供料批次。 */
    private record Used(Long batchId, Long itemId, BigDecimal qty) {
    }

    /** 最后一批：没退库、没报损、没留厂、前面批次没用掉的，全部算这一批用的。 */
    private static Map<Long, Used> usedUp(List<MfgIssue> rows) {
        Map<Long, Used> out = new LinkedHashMap<>();
        rows.forEach(i -> out.merge(i.getBatchId(), new Used(i.getBatchId(), i.getItemId(), i.getQty()),
                (a, b) -> new Used(a.batchId(), a.itemId(), a.qty().add(b.qty()))));
        return out;
    }

    /** 还有后续批次：按登记的用量。发过、这一批没填的物料按 0 列出来，下面会提示。 */
    private static Map<Long, Used> usedNow(List<MfgIssue> rows, List<LeftoverReq> used) {
        Map<Long, Used> out = new LinkedHashMap<>();
        Map<Long, BigDecimal> qty = used.stream().collect(Collectors.toMap(LeftoverReq::batchId, LeftoverReq::qty));
        rows.forEach(i -> out.putIfAbsent(i.getBatchId(), new Used(i.getBatchId(), i.getItemId(), qty.getOrDefault(i.getBatchId(), BigDecimal.ZERO))));
        return out;
    }

    /**
     * 发过料的品牌供料不能全部退掉还照样完工，否则成品的谱系里没有这种物料。
     * 返回用量少于理论用量 95% 的物料，要写物料平衡说明。只看有发料明细的物料：早期的单子按当前配方读用量，可能对不上。
     */
    private static List<String> requireMaterialUsed(List<Requirement> reqs, java.util.Collection<Used> used, BigDecimal actualQty, boolean more) {
        Map<Long, BigDecimal> net = new LinkedHashMap<>();
        used.forEach(u -> net.merge(u.itemId(), u.qty(), BigDecimal::add));
        List<String> none = new ArrayList<>();
        List<String> few = new ArrayList<>();
        for (Requirement r : reqs) {
            BigDecimal n = net.get(r.item().getId());
            // 返工另外换的包材没有理论用量，全部退掉也可以
            if (r.mode() != SupplyMode.BRAND || n == null || r.line().getQtyPer().signum() == 0) {
                continue;
            }
            BigDecimal need = r.line().getQtyPer().multiply(actualQty);
            if (n.signum() <= 0) {
                none.add(r.item().getName());
            } else if (n.compareTo(need.multiply(YIELD_MIN)) < 0) {
                few.add(r.item().getName() + (more ? " 用料 " : " 净发料 ") + plain(n) + "，理论用量 " + plain(need.setScale(4, RoundingMode.HALF_UP)) + " " + r.item().getUnit());
            }
        }
        if (!none.isEmpty() && more) {
            throw new BizException("请填写这一批用了多少：" + String.join("、", none) + "。分批完工时每种品牌供料都要登记，否则追溯不到这一批");
        }
        if (!none.isEmpty()) {
            throw new BizException(String.join("、", none) + " 已全部退库、报损或用在前面的批次，没有料可以核销，不能完工。实际用了料的先补料；整批没做成的走“整批报废”");
        }
        return few;
    }

    /** 累计产量超出计划 95%–102% 的说明。还有后续批次的只看有没有超出上限。 */
    public static Optional<String> yieldProblem(BigDecimal total, BigDecimal planned, boolean more, boolean single) {
        BigDecimal ratio = total.divide(planned, 4, RoundingMode.HALF_UP);
        if ((more || ratio.compareTo(YIELD_MIN) >= 0) && ratio.compareTo(YIELD_MAX) <= 0) {
            return Optional.empty();
        }
        return Optional.of((single ? "实际产量" : "各批合计的实际产量") + "为计划的 " + ratio.movePointRight(2).stripTrailingZeros().toPlainString()
                + "%，超出 95%–102% 的限度");
    }

    private void requireNoPendingChange(MfgOrder mo) {
        if (changes.existsByMoIdAndStatus(mo.getId(), com.cosmetic.scm.domain.PoChangeStatus.PENDING)) {
            throw new BizException(mo.getMoNo() + " 有待审批的变更，请先审批或撤回");
        }
    }

    /** 从受托厂寄存仓扣这张单的料。以前在库存作业里报废、盘亏过的，账面会不够，要先记到单子上。 */
    void takeFromConsignment(MfgOrder mo, Batch b, BigDecimal qty, TxnType type) {
        BigDecimal onHand = inventory.lockedQty(b.getId(), mo.getOemWarehouseId());
        if (onHand.compareTo(qty) < 0) {
            throw new BizException("寄存仓里批次 " + b.getBatchNo() + " 只有 " + plain(onHand) + "，" + mo.getMoNo() + " 要扣 " + plain(qty)
                    + "。差的 " + plain(qty.subtract(onHand)) + " 如果已经报废或盘亏，请质量部门先在生产单明细里“登记损耗”");
        }
        inventory.change(b, mo.getOemWarehouseId(), qty.negate(), type, mo.getMoNo());
    }

    /** 单子取消或整批报废后，等签批的加工费改价没有意义了，一起退回。 */
    void closeFeeChange(MfgOrder mo, String note) {
        feeChanges.findByMoIdAndStatus(mo.getId(), com.cosmetic.scm.domain.PriceChangeStatus.PENDING).forEach(c -> {
            c.setStatus(com.cosmetic.scm.domain.PriceChangeStatus.REJECTED);
            c.setDecidedBy(currentUser.usernameOrSystem());
            c.setDecidedAt(time.now());
            c.setDecisionNote(note);
            feeChanges.save(c);
        });
    }

    /** 等审批的变更同样一起退回。 */
    void closeChange(MfgOrder mo, String note) {
        changes.findByMoIdAndStatus(mo.getId(), com.cosmetic.scm.domain.PoChangeStatus.PENDING).forEach(c -> {
            c.setStatus(com.cosmetic.scm.domain.PoChangeStatus.REJECTED);
            c.setDecidedBy(currentUser.usernameOrSystem());
            c.setDecidedAt(time.now());
            c.setDecisionNote(note);
            changes.save(c);
        });
    }

    /** 受托厂对现在这一版提了异议、还没处理的，先别把料发过去。 */
    private void requireNoDispute(MfgOrder mo, String action) {
        MoFactoryReply last = factoryReplies.findFirstByMoIdOrderByIdDesc(mo.getId()).orElse(null);
        if (mo.getMoType() == MoType.OEM && MoFactoryReply.state(mo, last) == OemOrderRule.ReplyState.DISPUTED) {
            throw new BizException("受托厂对 " + mo.getMoNo() + " 提出了异议：" + last.getNote() + "。请先变更委托单或答复异议，再" + action);
        }
    }

    /** 返工单要的是原来那批成品，一件返工一件；另外领过的包材和工厂代采的物料列出来，没有理论用量。 */
    private List<Requirement> requirements(MfgOrder mo) {
        if (!mo.rework()) {
            return formulaRequirements(mo);
        }
        List<Requirement> out = new ArrayList<>();
        out.add(new Requirement(line(mo.getFgItemId(), BigDecimal.ONE, SupplyMode.BRAND), lookup.item(mo.getFgItemId()), SupplyMode.BRAND, mo.getPlannedQty()));
        issues.findByMoIdOrderByIdAsc(mo.getId()).stream().map(MfgIssue::getItemId).filter(id -> !id.equals(mo.getFgItemId())).distinct()
                .forEach(id -> out.add(new Requirement(line(id, BigDecimal.ZERO, SupplyMode.BRAND), lookup.item(id), SupplyMode.BRAND, BigDecimal.ZERO)));
        formulaRequirements(mo).stream().filter(r -> r.mode() == SupplyMode.OEM)
                .forEach(r -> out.add(new Requirement(line(r.item().getId(), BigDecimal.ZERO, SupplyMode.OEM), r.item(), SupplyMode.OEM, BigDecimal.ZERO)));
        return out;
    }

    private static BomLine line(Long itemId, BigDecimal qtyPer, SupplyMode mode) {
        BomLine l = new BomLine();
        l.setItemId(itemId);
        l.setQtyPer(qtyPer);
        l.setSupplyMode(mode);
        return l;
    }

    /** 一批不合格成品已经被返工单占用、库存还没减掉的：没发料的按计划数量，发到寄存仓还没核销的按净发料。 */
    BigDecimal inRework(Long batchId, Long exceptMoId) {
        BigDecimal sum = BigDecimal.ZERO;
        for (MfgOrder m : orders.findByReworkOfBatchIdInAndStatusInOrderById(List.of(batchId), List.of(MoStatus.PLANNED, MoStatus.ISSUED))) {
            if (m.getId().equals(exceptMoId)) {
                continue;
            }
            if (m.getStatus() == MoStatus.PLANNED) {
                sum = sum.add(m.getPlannedQty());
            } else if (m.getOemWarehouseId() != null) {
                sum = left(m).stream().filter(l -> l.row().getBatchId().equals(batchId)).map(Left::qty).reduce(sum, BigDecimal::add);
            }
        }
        return sum;
    }

    /** 成品配方的全部行，没按工序拆。 */
    private List<BomLine> productLines(MfgOrder mo) {
        return mo.getFormulaVersionId() == null ? master.bomLines(mo.getProductId()) : master.versionLines(mo.getFormulaVersionId());
    }

    private List<Requirement> formulaRequirements(MfgOrder mo) {
        Map<Long, Item> im = lookup.itemMap();
        List<Requirement> out = new ArrayList<>();
        for (BomLine l : OrderLines.of(mo, productLines(mo), im)) {
            SupplyMode mode = mo.getMoType() == MoType.OWN ? SupplyMode.BRAND : l.getSupplyMode();
            BigDecimal qty = l.getQtyPer().multiply(mo.getPlannedQty()).setScale(4, RoundingMode.UP);
            out.add(new Requirement(l, im.get(l.getItemId()), mode, qty));
        }
        return out;
    }

    private List<Long> ownWarehouseIds() {
        return warehouses.findByKind(WarehouseKind.OWN).stream().map(Warehouse::getId).toList();
    }

    private MfgOrder lock(Long id) {
        return orders.lockById(id).orElseThrow(() -> BizException.notFound("生产单"));
    }

    private MfgOrder require(Long id) {
        return orders.findById(id).orElseThrow(() -> BizException.notFound("生产单"));
    }

    /** 列表和明细都要的附加数据，一次查好：各批成品、受托厂的回复、有没有待审批的变更。 */
    private record Extra(Map<Long, List<MoOutput>> outputs, Map<Long, Batch> batches, Map<Long, MoFactoryReply> replies, java.util.Set<Long> changing) {

        ReworkView rework(MfgOrder m) {
            if (!m.rework()) {
                return null;
            }
            Batch b = batches.get(m.getReworkOfBatchId());
            return new ReworkView(b.getId(), b.getBatchNo(), b.getExtBatchNo(), b.getMfgDate(), b.getExpDate(), m.getReworkReason(), m.getReworkAssessment(), m.getReworkPlan(), m.getReworkDocNo());
        }
    }

    private Extra extra(List<MfgOrder> list) {
        List<Long> ids = list.stream().map(MfgOrder::getId).toList();
        Map<Long, List<MoOutput>> outs = outputs.byOrder(list.stream().filter(m -> m.getOutBatchId() != null).map(MfgOrder::getId).toList());
        List<Long> batchIds = java.util.stream.Stream.concat(outs.values().stream().flatMap(List::stream).map(MoOutput::getBatchId),
                list.stream().map(MfgOrder::getReworkOfBatchId).filter(java.util.Objects::nonNull)).distinct().toList();
        Map<Long, Batch> bm = batchIds.isEmpty() ? Map.of() : batches.findAllById(batchIds).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        return new Extra(outs, bm, factoryReplies.latest(ids), changes.findByStatusOrderById(com.cosmetic.scm.domain.PoChangeStatus.PENDING).stream()
                .map(MoChange::getMoId).collect(Collectors.toSet()));
    }

    private MoView toView(MfgOrder m, Map<Long, Item> im, Map<Long, Partner> pm) {
        return toView(m, im, pm, extra(List.of(m)), null, null);
    }

    private MoView toView(MfgOrder m, Map<Long, Item> im, Map<Long, Partner> pm, Extra extra,
                          String oemStage, OemReportStatus oemReport) {
        Item fg = im.get(m.getFgItemId());
        Partner f = pm.get(m.getFactoryId());
        boolean showPrice = com.cosmetic.scm.security.PriceAccess.allowed();
        BigDecimal yieldPct = m.getActualQty() == null || m.partlyDone() ? null
                : m.getActualQty().multiply(BigDecimal.valueOf(100)).divide(m.getPlannedQty(), 1, RoundingMode.HALF_UP);
        List<OutputView> outs = extra.outputs().getOrDefault(m.getId(), List.of()).stream().map(o -> {
            Batch b = extra.batches().get(o.getBatchId());
            return new OutputView(o.getId(), o.getSeqNo(), b.getId(), b.getBatchNo(), b.getExtBatchNo(), b.getMfgDate(), o.getActualQty(), o.getReceivedQty(),
                    o.getReceivedNote(), b.getStatus(), b.getStatus().getLabel(), o.getCreatedAt(), o.getReworkDate());
        }).toList();
        // 取消的、整批报废的不用再接单；已经完工的看以前的记录
        OemOrderRule.ReplyState reply = m.getMoType() != MoType.OEM || (m.getStatus() != MoStatus.PLANNED && m.getStatus() != MoStatus.ISSUED) || !m.visibleToFactory() ? null
                : MoFactoryReply.state(m, extra.replies().get(m.getId()));
        return new MoView(m.getId(), m.getMoNo(), m.getMoType(), m.getMoType().getLabel(), m.getFactoryId(),
                f == null ? null : f.getName(), m.getFgItemId(), fg.getCode(), fg.getName(), m.getPlannedQty(),
                m.getPlannedDate(), m.getStatus(), m.getStatus().getLabel(),
                outs.isEmpty() ? null : outs.stream().map(OutputView::batchNo).collect(Collectors.joining("、")),
                m.getActualQty(), m.getReceivedQty(), m.getReceivedNote(), yieldPct,
                showPrice ? m.getProcessingUnitFee() : null, showPrice ? m.getProcessingTaxRate() : null,
                m.getCreatedBy(), m.getCreatedAt(), oemStage, oemReport, oemReport == null ? null : oemReport.getLabel(),
                m.getCancelReason(), m.getCancelledBy(), m.getCancelledAt(),
                m.getIssuedAt() == null ? null : m.getIssuedAt().toLocalDate(), m.getMfgDateNote(),
                m.getScrapReason(), m.getScrappedBy(), m.getScrappedAt(),
                m.getApprovalStatus(), m.getApprovalStatus().getLabel(), m.getApprovalReason(), m.getApprovedBy(), m.getApprovedAt(), m.getApprovalNote(),
                m.getRevisionNo(), m.getRevisedAt(), reply, reply == null ? null : reply.getLabel(), extra.changing().contains(m.getId()), outs, m.getFinishNote(),
                m.getFirstPromisedDate(), m.getPromisedDate(), extra.rework(m),
                m.getStage(), m.getStage().getLabel(), fg.getUnit(), im.get(m.getProductId()).getName(), m.getBulkItemId() == null ? null : im.get(m.getBulkItemId()).getName(), shelfFrom(m), m.getBalanceNote());
    }

    private static String issueTypeLabel(String type) {
        return switch (type) {
            case "SUPPLEMENT" -> "超耗补料";
            case "RETURN" -> "余料退库";
            case LOSS -> "寄存仓损耗";
            case KEEP -> "余料留厂";
            case USE -> "分批核销";
            case "CHANGE" -> "加量补发";
            default -> "首次发料";
        };
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
