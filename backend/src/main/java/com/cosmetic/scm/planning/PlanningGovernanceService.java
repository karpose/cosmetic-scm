package com.cosmetic.scm.planning;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.ShortCache;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.master.Bom;
import com.cosmetic.scm.master.BomLine;
import com.cosmetic.scm.master.BomLineRepository;
import com.cosmetic.scm.master.BomRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.mes.WorkArea;
import com.cosmetic.scm.mes.WorkAreaRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.ProductionOrderCreator;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.purchase.PurchaseOrderCreator;
import com.cosmetic.scm.purchase.PurchaseService;
import com.cosmetic.scm.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 计划治理服务：
 * 1. 批量原子生成生产单与采购单（全成功或全回滚，防重/防部分成功）；
 * 2. S&OP 人工月度需求预测修正（大促/新品备货）；
 * 3. 计划快照冻结与计划达成率追踪；
 * 4. 计划主参数维护（物料安全库存/检验周期、BOM 损耗率、产线/受托厂日产能与换产耗时）。
 */
@Service
@RequiredArgsConstructor
public class PlanningGovernanceService {

    private static final Pattern MONTH_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    private final ProductionOrderCreator production;
    private final PurchaseOrderCreator purchase;
    private final PlanningService planning;
    private final DemandForecastOverrideRepository forecastOverrides;
    private final PlanSnapshotRepository snapshots;
    private final PlanSnapshotLineRepository snapshotLines;
    private final MfgOrderRepository mfgOrders;
    private final ItemRepository items;
    private final BomRepository boms;
    private final BomLineRepository bomLines;
    private final WorkAreaRepository workAreas;
    private final PartnerRepository partners;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final CurrentUser currentUser;
    private final ShortCache cache;
    private final TimeProvider time;
    private final ObjectMapper json;

    // ---------- 批量原子生单 ----------

    public record BatchMoLine(@NotNull Long factoryId, @NotNull Long fgItemId, @NotNull @Positive BigDecimal plannedQty,
                              @NotNull LocalDate plannedDate, LocalDate plannedStartDate, Long workAreaId,
                              @Min(1) @Max(100) Integer priority) {
    }

    public record BatchMoReq(@NotEmpty(message = "请至少选择一条计划行") @Valid List<BatchMoLine> lines) {
    }

    public record BatchPoLine(@NotNull Long supplierId, @NotNull Long itemId, @NotNull @Positive BigDecimal qty,
                              BigDecimal unitPrice, BigDecimal taxRate, LocalDate expectedDate) {
    }

    public record BatchPoReq(@NotEmpty(message = "请至少选择一条采购行") @Valid List<BatchPoLine> lines) {
    }

    public record BatchCreatedResult(List<String> docNos, int count) {
    }

    @Transactional
    public BatchCreatedResult batchCreateMos(BatchMoReq req) {
        List<String> nos = new ArrayList<>();
        for (BatchMoLine l : req.lines()) {
            ProductionService.MoView mo = production.create(new ProductionService.CreateMoReq(
                    l.factoryId(), l.fgItemId(), l.plannedQty(), l.plannedDate()));
            if (l.plannedStartDate() != null || l.workAreaId() != null || l.priority() != null) {
                MfgOrder entity = mfgOrders.findById(mo.id()).orElseThrow();
                if (l.plannedStartDate() != null && !l.plannedStartDate().isAfter(l.plannedDate())) {
                    entity.setPlannedStartDate(l.plannedStartDate());
                }
                if (l.workAreaId() != null) {
                    entity.setWorkAreaId(l.workAreaId());
                }
                if (l.priority() != null) {
                    entity.setPriority(l.priority());
                }
                mfgOrders.save(entity);
            }
            nos.add(mo.moNo());
        }
        cache.evictPrefix("planning:");
        audit.log("批量生成生产单", "共 " + nos.size() + " 张", String.join("、", nos));
        return new BatchCreatedResult(nos, nos.size());
    }

    @Transactional
    public BatchCreatedResult batchCreatePos(BatchPoReq req) {
        Map<Long, List<BatchPoLine>> bySupplier = new LinkedHashMap<>();
        for (BatchPoLine l : req.lines()) {
            bySupplier.computeIfAbsent(l.supplierId(), k -> new ArrayList<>()).add(l);
        }
        List<String> nos = new ArrayList<>();
        for (Map.Entry<Long, List<BatchPoLine>> e : bySupplier.entrySet()) {
            LocalDate earliestExpected = e.getValue().stream().map(BatchPoLine::expectedDate)
                    .filter(java.util.Objects::nonNull).min(LocalDate::compareTo).orElse(null);
            List<PurchaseService.PoLineReq> poLines = e.getValue().stream()
                    .map(l -> new PurchaseService.PoLineReq(l.itemId(), l.qty(), l.unitPrice(), l.taxRate()))
                    .toList();
            PurchaseService.PoView po = purchase.create(new PurchaseService.CreatePoReq(e.getKey(), poLines, earliestExpected));
            nos.add(po.poNo());
        }
        cache.evictPrefix("planning:");
        audit.log("批量生成采购单", "共 " + nos.size() + " 张", String.join("、", nos));
        return new BatchCreatedResult(nos, nos.size());
    }

    // ---------- S&OP 人工预测修正 ----------

    public record ForecastOverrideReq(@NotNull Long itemId,
                                      @NotBlank(message = "请填写月份（YYYY-MM）") String planMonth,
                                      @NotNull @DecimalMin(value = "0", message = "预测量不能为负") BigDecimal forecastQty,
                                      @Size(max = 300) String reason) {
    }

    public record ForecastOverrideView(Long id, Long itemId, String itemCode, String itemName, String unit,
                                       String planMonth, BigDecimal forecastQty, String reason,
                                       String updatedBy, LocalDateTime updatedAt) {
    }

    @Transactional(readOnly = true)
    public List<ForecastOverrideView> listForecastOverrides() {
        Map<Long, Item> im = lookup.itemMap();
        return forecastOverrides.findAllByOrderByPlanMonthAscItemIdAsc().stream().map(ov -> {
            Item i = im.get(ov.getItemId());
            return new ForecastOverrideView(ov.getId(), ov.getItemId(),
                    i == null ? "-" : i.getCode(), i == null ? "-" : i.getName(), i == null ? "" : i.getUnit(),
                    ov.getPlanMonth(), ov.getForecastQty(), ov.getReason(), ov.getUpdatedBy(), ov.getUpdatedAt());
        }).toList();
    }

    @Transactional
    public ForecastOverrideView saveForecastOverride(ForecastOverrideReq req) {
        String ym = req.planMonth().trim();
        if (!MONTH_PATTERN.matcher(ym).matches()) {
            throw new BizException("计划月份格式必须为 YYYY-MM（如 2027-02）");
        }
        Item item = lookup.item(req.itemId());
        if (item.getItemType() != ItemType.FG) {
            throw new BizException("仅支持对成品维护 S&OP 需求预测修正");
        }
        DemandForecastOverride ov = forecastOverrides.findByItemIdAndPlanMonth(req.itemId(), ym)
                .orElseGet(DemandForecastOverride::new);
        ov.setItemId(req.itemId());
        ov.setPlanMonth(ym);
        ov.setForecastQty(req.forecastQty());
        ov.setReason(req.reason() == null || req.reason().isBlank() ? null : req.reason().trim());
        ov.setUpdatedBy(currentUser.usernameOrSystem());
        ov.setUpdatedAt(time.now());
        forecastOverrides.save(ov);
        cache.evictPrefix("planning:");
        audit.log("维护S&OP预测修正", item.getCode() + " " + ym,
                "修正量 " + req.forecastQty().stripTrailingZeros().toPlainString() + " " + item.getUnit(), ov.getReason());
        return new ForecastOverrideView(ov.getId(), item.getId(), item.getCode(), item.getName(), item.getUnit(),
                ov.getPlanMonth(), ov.getForecastQty(), ov.getReason(), ov.getUpdatedBy(), ov.getUpdatedAt());
    }

    @Transactional
    public void deleteForecastOverride(Long id) {
        DemandForecastOverride ov = forecastOverrides.findById(id).orElseThrow(() -> BizException.notFound("预测修正记录"));
        Item item = lookup.item(ov.getItemId());
        forecastOverrides.delete(ov);
        cache.evictPrefix("planning:");
        audit.log("删除S&OP预测修正", item.getCode() + " " + ov.getPlanMonth(), null);
    }

    // ---------- 计划快照与达成率 ----------

    public record SnapshotPlanLine(@NotNull Long itemId, @NotNull @DecimalMin("0") BigDecimal plannedQty, Long factoryId) {
    }

    public record CreateSnapshotReq(@NotBlank(message = "请填写快照标题") @Size(max = 160) String title,
                                    @Valid PlanningService.PlanParams params,
                                    @Size(max = 500) String note,
                                    @Valid List<SnapshotPlanLine> planLines) {
    }

    public record SnapshotSummaryView(Long id, String snapshotNo, String title, String paramsJson,
                                      int fgCount, int belowRopCount, BigDecimal totalSuggested,
                                      String note, String createdBy, LocalDateTime createdAt) {
    }

    public record SnapshotLineView(Long itemId, String itemCode, String itemName, BigDecimal dailyDemand,
                                   BigDecimal availableQty, BigDecimal wipQty, BigDecimal reorderPoint,
                                   BigDecimal suggestedQty, BigDecimal plannedQty, Long factoryId, String factoryName,
                                   BigDecimal actualOrderedQty, BigDecimal actualCompletedQty,
                                   BigDecimal orderAttainmentPct, BigDecimal completionAttainmentPct) {
    }

    public record SnapshotDetailView(SnapshotSummaryView header, BigDecimal totalPlanned, BigDecimal totalOrdered,
                                     BigDecimal totalCompleted, BigDecimal overallOrderAttainmentPct,
                                     BigDecimal overallCompletionAttainmentPct, List<SnapshotLineView> lines) {
    }

    @Transactional
    public SnapshotSummaryView createSnapshot(CreateSnapshotReq req) {
        PlanningService.PlanParams params = req.params() == null ? new PlanningService.PlanParams(90, 30, 15, 60) : req.params();
        List<PlanningService.FgRow> rows = planning.finishedGoods(params);
        Map<Long, SnapshotPlanLine> overrideLines = req.planLines() == null ? Map.of()
                : req.planLines().stream().collect(Collectors.toMap(SnapshotPlanLine::itemId, x -> x, (a, b) -> b));

        LocalDateTime now = time.now();
        PlanSnapshot s = new PlanSnapshot();
        s.setSnapshotNo("SNP-" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        s.setTitle(req.title().trim());
        try {
            s.setParamsJson(json.writeValueAsString(params));
        } catch (Exception e) {
            s.setParamsJson(params.toString());
        }
        s.setFgCount(rows.size());
        s.setBelowRopCount((int) rows.stream().filter(PlanningService.FgRow::belowReorderPoint).count());
        s.setTotalSuggested(rows.stream().map(PlanningService.FgRow::suggested).reduce(BigDecimal.ZERO, BigDecimal::add));
        s.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        s.setCreatedBy(currentUser.usernameOrSystem());
        s.setCreatedAt(now);
        s.setLastOrderId(mfgOrders.maxOrderId());
        snapshots.save(s);

        for (PlanningService.FgRow r : rows) {
            SnapshotPlanLine pl = overrideLines.get(r.itemId());
            PlanSnapshotLine line = new PlanSnapshotLine();
            line.setSnapshotId(s.getId());
            line.setItemId(r.itemId());
            line.setItemCode(r.code());
            line.setItemName(r.name());
            line.setDailyDemand(r.dailyDemand());
            line.setAvailableQty(r.available());
            line.setWipQty(r.wip());
            line.setReorderPoint(r.reorderPoint());
            line.setSuggestedQty(r.suggested());
            line.setPlannedQty(pl != null ? pl.plannedQty() : r.suggested());
            line.setFactoryId(pl != null && pl.factoryId() != null ? pl.factoryId() : r.factoryId());
            snapshotLines.save(line);
        }
        audit.log("保存计划快照", s.getSnapshotNo(), s.getTitle() + "（" + s.getFgCount() + " 个成品，低于再订货点 " + s.getBelowRopCount() + " 个）");
        return toSummary(s);
    }

    @Transactional(readOnly = true)
    public List<SnapshotSummaryView> listSnapshots() {
        return snapshots.findTop100ByOrderByIdDesc().stream().map(PlanningGovernanceService::toSummary).toList();
    }

    @Transactional(readOnly = true)
    public SnapshotDetailView snapshotDetail(Long snapshotId) {
        PlanSnapshot s = snapshots.findById(snapshotId).orElseThrow(() -> BizException.notFound("计划快照"));
        List<PlanSnapshotLine> lines = snapshotLines.findBySnapshotIdOrderByItemCodeAsc(snapshotId);
        Map<Long, Partner> pm = lookup.partnerMap();

        // 统计快照创建后新下的生产单（排除取消/驳回/返工/配制料体）
        // 委托单按整秒记时，同秒内的先后不能靠时间戳区分。仅历史快照沿用时间判断。
        List<MfgOrder> candidates = s.getLastOrderId() == null
                ? mfgOrders.findAll().stream()
                        .filter(m -> m.getCreatedAt() != null && !m.getCreatedAt().isBefore(s.getCreatedAt()))
                        .toList()
                : mfgOrders.findByIdGreaterThan(s.getLastOrderId());
        List<MfgOrder> createdAfter = candidates.stream()
                .filter(m -> m.getStatus() != MoStatus.CANCELLED && m.getApprovalStatus() != PoApproval.REJECTED
                        && !m.rework() && !m.bulk())
                .toList();
        Map<Long, BigDecimal> orderedByItem = new HashMap<>();
        Map<Long, BigDecimal> completedByItem = new HashMap<>();
        for (MfgOrder mo : createdAfter) {
            orderedByItem.merge(mo.getFgItemId(), mo.getPlannedQty(), BigDecimal::add);
            if (mo.getActualQty() != null && mo.getActualQty().signum() > 0) {
                completedByItem.merge(mo.getFgItemId(), mo.getActualQty(), BigDecimal::add);
            }
        }

        BigDecimal totalPlanned = BigDecimal.ZERO;
        BigDecimal totalOrdered = BigDecimal.ZERO;
        BigDecimal totalCompleted = BigDecimal.ZERO;
        List<SnapshotLineView> views = new ArrayList<>();
        for (PlanSnapshotLine l : lines) {
            BigDecimal ord = orderedByItem.getOrDefault(l.getItemId(), BigDecimal.ZERO);
            BigDecimal comp = completedByItem.getOrDefault(l.getItemId(), BigDecimal.ZERO);
            Partner f = l.getFactoryId() == null ? null : pm.get(l.getFactoryId());
            totalPlanned = totalPlanned.add(l.getPlannedQty());
            totalOrdered = totalOrdered.add(ord);
            totalCompleted = totalCompleted.add(comp);
            views.add(new SnapshotLineView(l.getItemId(), l.getItemCode(), l.getItemName(),
                    l.getDailyDemand(), l.getAvailableQty(), l.getWipQty(), l.getReorderPoint(),
                    l.getSuggestedQty(), l.getPlannedQty(), l.getFactoryId(), f == null ? null : f.getName(),
                    ord, comp, pct(ord, l.getPlannedQty()), pct(comp, l.getPlannedQty())));
        }
        return new SnapshotDetailView(toSummary(s), totalPlanned, totalOrdered, totalCompleted,
                pct(totalOrdered, totalPlanned), pct(totalCompleted, totalPlanned), views);
    }

    private static BigDecimal pct(BigDecimal actual, BigDecimal target) {
        if (target == null || target.signum() <= 0) {
            return null;
        }
        return actual.multiply(new BigDecimal("100")).divide(target, 1, RoundingMode.HALF_UP);
    }

    private static SnapshotSummaryView toSummary(PlanSnapshot s) {
        return new SnapshotSummaryView(s.getId(), s.getSnapshotNo(), s.getTitle(), s.getParamsJson(),
                s.getFgCount(), s.getBelowRopCount(), s.getTotalSuggested(), s.getNote(), s.getCreatedBy(), s.getCreatedAt());
    }

    // ---------- 计划主参数维护（安全库存/检验周期/BOM损耗率/产能） ----------

    public record ItemPlanParamReq(@NotNull @DecimalMin("0") BigDecimal safetyStock,
                                   @Min(0) @Max(90) int qcLeadDays) {
    }

    public record BomScrapItem(@NotNull Long itemId, @NotNull @DecimalMin("0") @DecimalMax("50") BigDecimal scrapPct) {
    }

    public record BomScrapReq(@NotEmpty @Valid List<BomScrapItem> lines) {
    }

    public record WorkAreaCapReq(@DecimalMin("0") BigDecimal dailyCapacity,
                                 @NotNull @DecimalMin("0") @DecimalMax("72") BigDecimal changeoverHours) {
    }

    public record PartnerCapReq(@DecimalMin("0") BigDecimal dailyCapacity) {
    }

    public record ItemParamView(Long itemId, String code, String name, String itemType, String unit,
                                BigDecimal safetyStock, int qcLeadDays) {
    }

    public record WorkAreaCapView(Long id, String name, boolean active, BigDecimal dailyCapacity, BigDecimal changeoverHours) {
    }

    public record PartnerCapView(Long id, String code, String name, PartnerKind kind, BigDecimal dailyCapacity) {
    }

    public record PlanningParamsOverview(List<ItemParamView> items, List<WorkAreaCapView> workAreas,
                                         List<PartnerCapView> factories) {
    }

    @Transactional(readOnly = true)
    public PlanningParamsOverview listPlanningParams() {
        List<ItemParamView> itemViews = items.findAll().stream()
                .filter(Item::isActive)
                .sorted(Comparator.comparing((Item i) -> i.getItemType().ordinal()).thenComparing(Item::getCode))
                .map(i -> new ItemParamView(i.getId(), i.getCode(), i.getName(), i.getItemType().name(), i.getUnit(),
                        i.getSafetyStock() == null ? BigDecimal.ZERO : i.getSafetyStock(), i.getQcLeadDays()))
                .toList();
        List<WorkAreaCapView> areaViews = workAreas.findAllByOrderByName().stream()
                .map(a -> new WorkAreaCapView(a.getId(), a.getName(), a.isActive(), a.getDailyCapacity(),
                        a.getChangeoverHours() == null ? BigDecimal.ZERO : a.getChangeoverHours()))
                .toList();
        List<PartnerCapView> factoryViews = partners.findAll().stream()
                .filter(p -> p.getKind() == PartnerKind.OEM || p.getKind() == PartnerKind.OWN_FACTORY)
                .sorted(Comparator.comparing(Partner::getCode))
                .map(p -> new PartnerCapView(p.getId(), p.getCode(), p.getName(), p.getKind(), p.getDailyCapacity()))
                .toList();
        return new PlanningParamsOverview(itemViews, areaViews, factoryViews);
    }

    @Transactional
    public ItemParamView updateItemPlanParams(Long itemId, ItemPlanParamReq req) {
        Item item = lookup.item(itemId);
        item.setSafetyStock(req.safetyStock());
        item.setQcLeadDays(req.qcLeadDays());
        items.save(item);
        cache.evictPrefix("planning:");
        audit.log("维护物料计划参数", item.getCode(),
                "安全库存=" + req.safetyStock().stripTrailingZeros().toPlainString() + " " + item.getUnit()
                        + "，标准检验周期=" + req.qcLeadDays() + " 天");
        return new ItemParamView(item.getId(), item.getCode(), item.getName(), item.getItemType().name(), item.getUnit(),
                item.getSafetyStock(), item.getQcLeadDays());
    }

    @Transactional
    public void updateBomScrap(Long fgItemId, BomScrapReq req) {
        Item fg = lookup.item(fgItemId);
        Bom bom = boms.findByFgItemId(fgItemId).orElseThrow(() -> new BizException(fg.getName() + " 没有生效 BOM"));
        List<BomLine> existing = bomLines.findByBomIdOrderByLineNo(bom.getId());
        Map<Long, BigDecimal> patch = req.lines().stream().collect(Collectors.toMap(BomScrapItem::itemId, BomScrapItem::scrapPct, (a, b) -> b));
        int updated = 0;
        for (BomLine l : existing) {
            if (patch.containsKey(l.getItemId())) {
                l.setScrapPct(patch.get(l.getItemId()));
                bomLines.save(l);
                updated++;
            }
        }
        cache.evictPrefix("planning:");
        audit.log("维护BOM工艺损耗率", fg.getCode(), "更新 " + updated + " 行物料损耗率");
    }

    @Transactional
    public WorkAreaCapView updateWorkAreaCapacity(Long workAreaId, WorkAreaCapReq req) {
        WorkArea wa = workAreas.findById(workAreaId).orElseThrow(() -> BizException.notFound("生产区域"));
        wa.setDailyCapacity(req.dailyCapacity());
        wa.setChangeoverHours(req.changeoverHours());
        workAreas.save(wa);
        audit.log("维护产线APS产能", wa.getName(),
                "日产能=" + req.dailyCapacity() + "，换产清场=" + req.changeoverHours() + " 小时");
        return new WorkAreaCapView(wa.getId(), wa.getName(), wa.isActive(), wa.getDailyCapacity(), wa.getChangeoverHours());
    }

    @Transactional
    public PartnerCapView updatePartnerCapacity(Long partnerId, PartnerCapReq req) {
        Partner p = partners.findById(partnerId).orElseThrow(() -> BizException.notFound("往来单位"));
        if (p.getKind() != PartnerKind.OEM && p.getKind() != PartnerKind.OWN_FACTORY) {
            throw new BizException("仅支持为受托生产企业或自有工厂维护日产能");
        }
        p.setDailyCapacity(req.dailyCapacity());
        partners.save(p);
        audit.log("维护工厂APS产能", p.getCode(), p.getName() + " 日产能=" + req.dailyCapacity());
        return new PartnerCapView(p.getId(), p.getCode(), p.getName(), p.getKind(), p.getDailyCapacity());
    }
}
