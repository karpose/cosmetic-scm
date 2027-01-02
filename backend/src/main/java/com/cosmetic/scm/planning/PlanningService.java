package com.cosmetic.scm.planning;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dealer.DealerOrder;
import com.cosmetic.scm.dealer.DealerOrderLine;
import com.cosmetic.scm.dealer.DealerOrderLineRepository;
import com.cosmetic.scm.dealer.DealerOrderRepository;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.DealerOrderStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.SupplyMode;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.DemandForecast;
import com.cosmetic.scm.domain.rules.OrderLot;
import com.cosmetic.scm.domain.rules.Replenishment;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.BomLine;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.OrderLines;
import com.cosmetic.scm.purchase.PoLine;
import com.cosmetic.scm.purchase.PoLineRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.sales.SalesOrder;
import com.cosmetic.scm.sales.SalesOrderRepository;
import com.cosmetic.scm.sales.SoLine;
import com.cosmetic.scm.sales.SoLineRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 补货建议、需求预测、MRP（含损耗率/安全库存/寄售余料/分时段）与齐套预检（只读计算，不写库）。
 */
@Service
@RequiredArgsConstructor
public class PlanningService {

    /** 成品默认按 100 件取整；包材按 1 个取整；原料保留 4 位小数。 */
    private static final BigDecimal FG_LOT = new BigDecimal("100");
    private static final double NEAR_EXPIRY = 0.5;
    private static final int FORECAST_MONTHS = 3;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final SalesOrderRepository salesOrders;
    private final SoLineRepository soLines;
    private final DealerOrderRepository dealerOrders;
    private final DealerOrderLineRepository dealerOrderLines;
    private final StockRepository stocks;
    private final BatchRepository batches;
    private final MfgOrderRepository mfgOrders;
    private final com.cosmetic.scm.production.OwnProductionRepository ownProduction;
    private final PurchaseOrderRepository purchaseOrders;
    private final PoLineRepository poLines;
    private final MasterService master;
    private final com.cosmetic.scm.sourcing.SupplierPriceRepository supplierPrices;
    private final com.cosmetic.scm.salesreturn.SalesReturnRepository salesReturns;
    private final com.cosmetic.scm.salesreturn.SalesReturnLineRepository returnLines;
    private final MasterLookup lookup;
    private final com.cosmetic.scm.approvedlist.ApprovedSources approvedSources;
    private final com.cosmetic.scm.production.ConsignmentStock consignment;
    private final com.cosmetic.scm.sourcing.SupplyTerms supplyTerms;
    private final com.cosmetic.scm.supplierreturn.SupplierReturnRepository supplierReturns;
    private final com.cosmetic.scm.purchase.RequestProgress requestProgress;
    private final DemandForecastOverrideRepository forecastOverrides;
    private final TimeProvider time;

    /** useForecast：按未来 3 个月预测（含人工修正）算日均；excludeNearExpiry：核算可用库存时剔除临期批次。 */
    public record PlanParams(@Min(7) @Max(365) int windowDays, @Min(0) @Max(180) int leadDays,
                             @Min(0) @Max(180) int safetyDays, @Min(0) @Max(365) int coverDays,
                             boolean useForecast, boolean excludeNearExpiry) {

        public PlanParams(int windowDays, int leadDays, int safetyDays, int coverDays) {
            this(windowDays, leadDays, safetyDays, coverDays, false, false);
        }

        public PlanParams(int windowDays, int leadDays, int safetyDays, int coverDays, boolean useForecast) {
            this(windowDays, leadDays, safetyDays, coverDays, useForecast, false);
        }
    }

    public record MonthQty(String month, BigDecimal qty) {
    }

    /**
     * leadDays：算再订货点用的天数；登记了生产方周期的是 factoryLeadDays + materialLeadDays + qcLeadDays，否则是页面上填的天数 + qcLeadDays。
     * firmDemand：已提交待审核的经销商订货单确定性需求（净可用库存计算时扣减）。
     */
    public record FgRow(Long itemId, String code, String name, String unit, BigDecimal shipped, List<MonthQty> monthly,
                        BigDecimal dailyDemand, BigDecimal available, BigDecimal nearExpiry, BigDecimal pendingRelease,
                        BigDecimal wip, BigDecimal projected, BigDecimal safetyStock, BigDecimal reorderPoint,
                        Integer daysOfSupply, boolean belowReorderPoint, BigDecimal suggested, Long factoryId,
                        String factoryName, BigDecimal unitCost, BigDecimal listPrice, List<MonthQty> forecast,
                        String forecastMethod, BigDecimal forecastDaily,
                        int leadDays, Integer factoryLeadDays, Integer materialLeadDays, BigDecimal need,
                        BigDecimal minOrderQty, BigDecimal orderMultiple, Integer coverAfterDays,
                        BigDecimal firmDemand, boolean hasForecastOverride, int qcLeadDays) {

        /** 无价格权限时脱敏成本与指导价。 */
        public FgRow withoutPrice() {
            return new FgRow(itemId, code, name, unit, shipped, monthly, dailyDemand, available, nearExpiry,
                    pendingRelease, wip, projected, safetyStock, reorderPoint, daysOfSupply, belowReorderPoint,
                    suggested, factoryId, factoryName, null, null, forecast, forecastMethod, forecastDaily,
                    leadDays, factoryLeadDays, materialLeadDays, need, minOrderQty, orderMultiple, coverAfterDays,
                    firmDemand, hasForecastOverride, qcLeadDays);
        }
    }

    public record PlanLine(@NotNull Long fgItemId, @NotNull @Positive BigDecimal qty, Long factoryId) {
    }

    public record MaterialReq(@NotEmpty(message = "请至少选择一个成品") @Valid List<PlanLine> lines) {
    }

    /** requested：已申请还没下采购单的；consignmentFree：受托厂可复用寄售余料；safetyStock：物料安全库存；scrapQty：其中工艺损耗放大数量。 */
    public record MaterialRow(Long itemId, String code, String name, String unit, String itemType, BigDecimal gross,
                              BigDecimal openOrders, BigDecimal onHand, BigDecimal quarantine, BigDecimal onOrder,
                              BigDecimal suggested, Long supplierId, String supplierName, boolean supplierUsable,
                              List<String> usedBy, BigDecimal unitCost,
                              BigDecimal contractPrice, BigDecimal contractTaxRate, String sourceNote,
                              BigDecimal need, Integer leadDays, BigDecimal minOrderQty, BigDecimal orderMultiple, BigDecimal requested,
                              BigDecimal consignmentFree, BigDecimal safetyStock, BigDecimal scrapQty, int qcLeadDays) {
    }

    /** 一种料现在的情况，提采购申请和转采购单时看。requested：已申请还没下单；reserved：已计划还没发料的占用。 */
    public record MaterialNow(Long itemId, BigDecimal onHand, BigDecimal quarantine, BigDecimal onOrder, BigDecimal requested, BigDecimal reserved,
                              Long supplierId) {
    }

    public record KittingShortage(Long itemId, String itemCode, String itemName, String unit,
                                  BigDecimal requiredQty, BigDecimal allocatedQty, BigDecimal shortQty,
                                  BigDecimal quarantineQty, BigDecimal onOrderQty, String supplyHint,
                                  LocalDate earliestPoEta, boolean poLate, BigDecimal expiringBeforePlanQty) {
    }

    /** needBy：物料最晚哪天要到，计划日期减去登记的生产周期；没登记周期的就是计划日期。 */
    public record KittingOrderRow(Long moId, String moNo, MoType moType, String moTypeLabel,
                                  String factoryName, Long fgItemId, String fgCode, String fgName,
                                  BigDecimal plannedQty, LocalDate plannedDate,
                                  int totalBrandItems, int readyItems, BigDecimal kittingPct,
                                  String status, String statusLabel, List<KittingShortage> shortages, LocalDate needBy,
                                  int priority) {
    }

    public record TimePhasedReq(@Min(4) @Max(16) Integer weeks, @Valid List<PlanLine> lines) {
    }

    public record TimeBucket(String weekLabel, LocalDate weekStart, LocalDate weekEnd,
                             BigDecimal grossReq, BigDecimal scheduledReceipt, BigDecimal projectedEnd,
                             BigDecimal netShortage, LocalDate suggestedOrderDate) {
    }

    public record TimePhasedMaterialRow(Long itemId, String code, String name, String unit, String itemType,
                                        BigDecimal openingAvailable, BigDecimal safetyStock, Integer leadDays,
                                        BigDecimal totalGross, BigDecimal totalScheduledReceipt, BigDecimal totalShortage,
                                        LocalDate earliestOrderDate, Long supplierId, String supplierName,
                                        List<TimeBucket> buckets) {
    }

    // ---------- 成品 ----------

    @Transactional(readOnly = true)
    public List<FgRow> finishedGoods(PlanParams params) {
        Replenishment.Params p = new Replenishment.Params(params.windowDays(), params.leadDays(), params.safetyDays(),
                params.coverDays());
        LocalDate today = time.today();
        LocalDate from = today.minusDays(params.windowDays() - 1L);
        YearMonth thisMonth = YearMonth.from(today);

        // 出库：观察期合计 + 按月汇总（预测最多看 36 个月）
        LocalDate historyFrom = thisMonth.minusMonths(DemandForecast.MAX_HISTORY_MONTHS).atDay(1);
        List<SalesOrder> sos = salesOrders.findByOrderDateGreaterThanEqual(from.isBefore(historyFrom) ? from : historyFrom);
        Map<Long, LocalDate> soDate = sos.stream().collect(Collectors.toMap(SalesOrder::getId, SalesOrder::getOrderDate));
        Map<Long, BigDecimal> shipped = new HashMap<>();
        Map<Long, Map<YearMonth, BigDecimal>> monthly = new HashMap<>();
        for (SoLine l : sos.isEmpty() ? List.<SoLine>of() : soLines.findBySoIdIn(soDate.keySet())) {
            LocalDate d = soDate.get(l.getSoId());
            if (!d.isBefore(from)) {
                shipped.merge(l.getItemId(), l.getQty(), BigDecimal::add);
            }
            if (!d.isBefore(historyFrom)) {
                monthly.computeIfAbsent(l.getItemId(), k -> new HashMap<>()).merge(YearMonth.from(d), l.getQty(), BigDecimal::add);
            }
        }

        // 退货不算需求，召回回收的不扣
        List<com.cosmetic.scm.salesreturn.SalesReturn> rets = salesReturns.findByReturnDateGreaterThanEqual(from.isBefore(historyFrom) ? from : historyFrom)
                .stream().filter(r -> r.getRecallId() == null).toList();
        Map<Long, LocalDate> retDate = rets.stream().collect(Collectors.toMap(com.cosmetic.scm.salesreturn.SalesReturn::getId, com.cosmetic.scm.salesreturn.SalesReturn::getReturnDate));
        Map<Long, BigDecimal> returned = new HashMap<>();
        for (var l : rets.isEmpty() ? List.<com.cosmetic.scm.salesreturn.SalesReturnLine>of() : returnLines.findByReturnIdIn(retDate.keySet())) {
            LocalDate d = retDate.get(l.getReturnId());
            if (!d.isBefore(from)) {
                returned.merge(l.getItemId(), l.getQty(), BigDecimal::add);
            }
            if (!d.isBefore(historyFrom)) {
                monthly.computeIfAbsent(l.getItemId(), k -> new HashMap<>()).merge(YearMonth.from(d), l.getQty().negate(), BigDecimal::add);
            }
        }

        // 确定性未发需求：已提交待审核的经销商订货单
        Map<Long, BigDecimal> firmDemandMap = new HashMap<>();
        List<DealerOrder> openDealers = dealerOrders.findByStatus(DealerOrderStatus.SUBMITTED);
        if (!openDealers.isEmpty()) {
            List<Long> dIds = openDealers.stream().map(DealerOrder::getId).toList();
            for (DealerOrderLine dl : dealerOrderLines.findByOrderIdIn(dIds)) {
                firmDemandMap.merge(dl.getItemId(), dl.getQty(), BigDecimal::add);
            }
        }

        // S&OP 人工月度预测修正（未来 3 个月）
        List<String> horizonMonths = new ArrayList<>();
        for (int i = 0; i < FORECAST_MONTHS; i++) {
            horizonMonths.add(thisMonth.plusMonths(i).toString());
        }
        Map<Long, Map<String, BigDecimal>> overrideMap = new HashMap<>();
        for (DemandForecastOverride ov : forecastOverrides.findByPlanMonthIn(horizonMonths)) {
            overrideMap.computeIfAbsent(ov.getItemId(), k -> new HashMap<>()).put(ov.getPlanMonth(), ov.getForecastQty());
        }

        // 库存：自有仓已放行（另算临期部分）、待上市放行
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        List<Stock> rows = stocks.findByQtyGreaterThan(BigDecimal.ZERO);
        Map<Long, Batch> bm = batches.findAllById(rows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, BigDecimal> available = new HashMap<>();
        Map<Long, BigDecimal> nearExpiry = new HashMap<>();
        Map<Long, BigDecimal> pending = new HashMap<>();
        for (Stock s : rows) {
            Batch b = bm.get(s.getBatchId());
            WarehouseKind kind = wm.get(s.getWarehouseId()).getKind();
            if (ShelfLife.isExpired(b.getExpDate(), today)) {
                continue;
            }
            if (b.getStatus() == BatchStatus.RELEASED && kind == WarehouseKind.OWN) {
                available.merge(s.getItemId(), s.getQty(), BigDecimal::add);
                Double ratio = ShelfLife.remainingRatio(b.getMfgDate(), b.getExpDate(), today);
                if (ratio != null && ratio < NEAR_EXPIRY) {
                    nearExpiry.merge(s.getItemId(), s.getQty(), BigDecimal::add);
                }
            } else if (b.getStatus() == BatchStatus.PENDING_RELEASE && kind != WarehouseKind.RETURN) {
                pending.merge(s.getItemId(), s.getQty(), BigDecimal::add);
            }
        }

        // 在制：已计划、已发料的生产 / 委托单（排除已驳回的委托单）
        Map<Long, BigDecimal> wip = mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .filter(m -> !m.bulk() && m.getApprovalStatus() != PoApproval.REJECTED)
                .collect(Collectors.toMap(MfgOrder::getFgItemId, MfgOrder::remainingQty, BigDecimal::add));
        Map<Long, Long> lastFactory = new HashMap<>();
        for (MfgOrder m : mfgOrders.findTop300ByOrderByIdDesc()) {
            if (!m.bulk() && !m.filling() && m.getApprovalStatus() != PoApproval.REJECTED) {
                lastFactory.putIfAbsent(m.getFgItemId(), m.getFactoryId());
            }
        }
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, BigDecimal> cost = master.unitCosts();
        boolean ownOn = ownProduction.current().isEnabled();
        if (!ownOn) {
            lastFactory.values().removeIf(id -> pm.get(id).getKind() == PartnerKind.OWN_FACTORY);
        }

        List<Item> goods = lookup.itemMap().values().stream().filter(i -> i.getItemType() == ItemType.FG && i.isActive())
                .sorted(Comparator.comparing(Item::getCode)).toList();
        var terms = supplyTerms.ofItems(goods.stream().map(Item::getId).toList());
        for (Item fg : goods) {
            List<com.cosmetic.scm.sourcing.SupplyTerm> of = terms.ofItem(fg.getId());
            if (of.size() == 1 && (ownOn || pm.get(of.get(0).getPartnerId()).getKind() != PartnerKind.OWN_FACTORY)) {
                lastFactory.putIfAbsent(fg.getId(), of.get(0).getPartnerId());
            }
        }
        MaterialLead materialLead = supplyTerms.anyLead() ? new MaterialLead(goods, pm) : null;

        List<FgRow> out = new ArrayList<>();
        for (Item fg : goods) {
            Long id = fg.getId();
            BigDecimal firm = firmDemandMap.getOrDefault(id, BigDecimal.ZERO);
            BigDecimal rawAvail = available.getOrDefault(id, BigDecimal.ZERO);
            BigDecimal near = nearExpiry.getOrDefault(id, BigDecimal.ZERO);
            BigDecimal effectiveAvail = (params.excludeNearExpiry() ? rawAvail.subtract(near).max(BigDecimal.ZERO) : rawAvail)
                    .subtract(firm).max(BigDecimal.ZERO);
            BigDecimal inPipe = pending.getOrDefault(id, BigDecimal.ZERO).add(wip.getOrDefault(id, BigDecimal.ZERO));

            DemandForecast.Result fc = DemandForecast.forecast(history(monthly.getOrDefault(id, Map.of()), thisMonth), FORECAST_MONTHS);
            Map<String, BigDecimal> ov = overrideMap.getOrDefault(id, Map.of());
            boolean hasOverride = !ov.isEmpty();
            List<MonthQty> forecast = new ArrayList<>();
            BigDecimal fcTotal = BigDecimal.ZERO;
            for (int i = 0; i < FORECAST_MONTHS; i++) {
                String ym = horizonMonths.get(i);
                BigDecimal q = ov.containsKey(ym) ? ov.get(ym) : fc.next().get(i);
                forecast.add(new MonthQty(ym, q));
                fcTotal = fcTotal.add(q);
            }
            BigDecimal fcDaily = fcTotal.divide(BigDecimal.valueOf(daysIn(thisMonth, FORECAST_MONTHS)), 4, RoundingMode.HALF_UP);
            String forecastMethod = hasOverride
                    ? (fc.method() == DemandForecast.Method.NONE ? "人工预测" : fc.method().getLabel() + "(含修正)")
                    : fc.method().getLabel();

            Partner f = pm.get(lastFactory.get(id));
            var term = f == null ? null : terms.of(f.getId(), id);
            OrderLot lot = (term == null ? OrderLot.ANY : term.lot()).orMultiple(FG_LOT);
            BigDecimal net = shipped.getOrDefault(id, BigDecimal.ZERO).subtract(returned.getOrDefault(id, BigDecimal.ZERO)).max(BigDecimal.ZERO);
            boolean useFc = params.useForecast() && (fc.method() != DemandForecast.Method.NONE || hasOverride);
            Function<Replenishment.Params, Replenishment.Result> calc = x -> useFc
                    ? Replenishment.calcFromDaily(fcDaily, effectiveAvail, inPipe, x, lot)
                    : Replenishment.calc(net, effectiveAvail, inPipe, x, lot);
            Integer factoryLead = term == null ? null : term.getLeadDays();
            Integer prepLead = factoryLead == null ? null
                    : materialLead == null ? null : materialLead.of(fg, f, lot.roundUp(calc.apply(p).dailyDemand().multiply(BigDecimal.valueOf(Math.max(1, p.coverDays())))));
            int qcDays = Math.max(0, fg.getQcLeadDays());
            int leadDays = (factoryLead == null ? p.leadDays() : factoryLead + (prepLead == null ? 0 : prepLead)) + qcDays;
            Replenishment.Result r = calc.apply(new Replenishment.Params(p.windowDays(), leadDays, p.safetyDays(), p.coverDays()));
            List<MonthQty> months = new ArrayList<>();
            for (int i = 2; i >= 0; i--) {
                YearMonth ym = thisMonth.minusMonths(i);
                months.add(new MonthQty(ym.toString(), monthly.getOrDefault(id, Map.of()).getOrDefault(ym, BigDecimal.ZERO).max(BigDecimal.ZERO)));
            }
            Integer coverAfter = r.dailyDemand().signum() == 0 ? null
                    : r.projected().add(r.suggested()).divide(r.dailyDemand(), 0, RoundingMode.DOWN).intValue();
            out.add(new FgRow(id, fg.getCode(), fg.getName(), fg.getUnit(), shipped.getOrDefault(id, BigDecimal.ZERO),
                    months, r.dailyDemand(), rawAvail,
                    near, pending.getOrDefault(id, BigDecimal.ZERO),
                    wip.getOrDefault(id, BigDecimal.ZERO), r.projected(), r.safetyStock(), r.reorderPoint(),
                    r.daysOfSupply(), r.belowReorderPoint(), r.suggested(), f == null ? null : f.getId(),
                    f == null ? null : f.getName(), cost.get(id), fg.getListPrice(), forecast, forecastMethod, fcDaily,
                    leadDays, factoryLead, prepLead, r.need(), term == null ? null : term.getMinOrderQty(),
                    term == null ? null : term.getOrderMultiple(), coverAfter,
                    firm, hasOverride, qcDays));
        }
        return out;
    }

    /** 从首次出库到上个完整自然月的月度出库量（旧 → 新）。当月还没过完，不算。 */
    private static List<BigDecimal> history(Map<YearMonth, BigDecimal> months, YearMonth thisMonth) {
        YearMonth first = months.keySet().stream().filter(m -> m.isBefore(thisMonth)).min(YearMonth::compareTo).orElse(null);
        List<BigDecimal> out = new ArrayList<>();
        if (first != null) {
            for (YearMonth m = first; m.isBefore(thisMonth); m = m.plusMonths(1)) {
                out.add(months.getOrDefault(m, BigDecimal.ZERO).max(BigDecimal.ZERO));
            }
        }
        return out;
    }

    private static long daysIn(YearMonth start, int months) {
        return ChronoUnit.DAYS.between(start.atDay(1), start.plusMonths(months).atDay(1));
    }

    /** 结合 BOM 工艺损耗率计算毛需求。 */
    public static BigDecimal grossWithScrap(BomLine b, BigDecimal plannedQty) {
        BigDecimal base = b.getQtyPer().multiply(plannedQty);
        BigDecimal scrap = b.getScrapPct();
        if (scrap != null && scrap.signum() > 0) {
            base = base.multiply(BigDecimal.ONE.add(scrap.divide(HUNDRED, 6, RoundingMode.HALF_UP)));
        }
        return base.setScale(4, RoundingMode.UP);
    }

    // ---------- 物料 ----------

    @Transactional(readOnly = true)
    public List<MaterialRow> materials(MaterialReq req) {
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, BigDecimal> gross = new LinkedHashMap<>();
        Map<Long, BigDecimal> scrapTotals = new HashMap<>();
        Map<Long, List<String>> usedBy = new HashMap<>();
        for (PlanLine l : req.lines()) {
            Item fg = im.get(l.fgItemId());
            if (fg == null || fg.getItemType() != ItemType.FG) {
                throw new BizException("只能为成品做物料计划");
            }
            boolean own = l.factoryId() != null && pm.get(l.factoryId()) != null
                    && pm.get(l.factoryId()).getKind() == PartnerKind.OWN_FACTORY;
            List<BomLine> bom = master.bomLines(fg.getId());
            if (bom.isEmpty()) {
                throw new BizException(fg.getName() + " 没有生效配方，首版配方录入后要质量安全负责人签批才生效");
            }
            for (BomLine b : bom) {
                if (own || b.getSupplyMode() == SupplyMode.BRAND) {
                    BigDecimal pure = b.getQtyPer().multiply(l.qty()).setScale(4, RoundingMode.UP);
                    BigDecimal withScrap = grossWithScrap(b, l.qty());
                    gross.merge(b.getItemId(), withScrap, BigDecimal::add);
                    scrapTotals.merge(b.getItemId(), withScrap.subtract(pure).max(BigDecimal.ZERO), BigDecimal::add);
                    String scrapNote = b.getScrapPct() != null && b.getScrapPct().signum() > 0
                            ? "（含损耗 " + b.getScrapPct().stripTrailingZeros().toPlainString() + "%）" : "";
                    usedBy.computeIfAbsent(b.getItemId(), k -> new ArrayList<>())
                            .add(fg.getName() + " × " + l.qty().stripTrailingZeros().toPlainString() + scrapNote);
                }
            }
        }

        MaterialSupply supply = materialSupply(im);
        boolean showPrice = com.cosmetic.scm.security.PriceAccess.allowed();
        SupplierPicks picks = pickSuppliers(gross.keySet());
        var terms = supplyTerms.ofItems(gross.keySet());

        List<MaterialRow> out = new ArrayList<>();
        for (Map.Entry<Long, BigDecimal> e : gross.entrySet()) {
            Item m = im.get(e.getKey());
            BigDecimal safety = m.getSafetyStock() == null ? BigDecimal.ZERO : m.getSafetyStock().max(BigDecimal.ZERO);
            BigDecimal need = e.getValue()
                    .add(supply.openNeed().getOrDefault(m.getId(), BigDecimal.ZERO))
                    .add(safety)
                    .subtract(supply.have(m.getId()))
                    .subtract(supply.requested().getOrDefault(m.getId(), BigDecimal.ZERO))
                    .max(BigDecimal.ZERO);
            var cp = picks.contracts().get(m.getId());
            Long sid = picks.supplierOf().get(m.getId());
            var term = sid == null ? null : terms.of(sid, m.getId());
            OrderLot lot = (term == null ? OrderLot.ANY : term.lot()).orMultiple(m.getItemType() == ItemType.PK ? BigDecimal.ONE : null);
            Partner sup = sid == null ? null : pm.get(sid);
            String sourceNote = sup == null ? null
                    : picks.listed().text(picks.listed().order(sid, m.getId(), null), sup.getName(), m.getName(), sid, m.getId(), null);
            int qcDays = Math.max(0, m.getQcLeadDays());
            Integer totalLead = term == null || term.getLeadDays() == null ? null : term.getLeadDays() + qcDays;
            out.add(new MaterialRow(m.getId(), m.getCode(), m.getName(), m.getUnit(), m.getItemType().name(), e.getValue(),
                    supply.openNeed().getOrDefault(m.getId(), BigDecimal.ZERO), supply.onHand().getOrDefault(m.getId(), BigDecimal.ZERO),
                    supply.quarantine().getOrDefault(m.getId(), BigDecimal.ZERO), supply.onOrder().getOrDefault(m.getId(), BigDecimal.ZERO),
                    lot.roundUp(need), sup == null ? null : sup.getId(),
                    sup == null ? null : sup.getName(), sup != null && picks.usable().getOrDefault(sup.getId(), false),
                    usedBy.getOrDefault(m.getId(), List.of()), showPrice ? m.getStdCost() : null,
                    showPrice && cp != null ? cp.getUnitPrice() : null,
                    showPrice && cp != null ? cp.getTaxRate() : null, sourceNote,
                    need, totalLead, term == null ? null : term.getMinOrderQty(), term == null ? null : term.getOrderMultiple(),
                    supply.requested().getOrDefault(m.getId(), BigDecimal.ZERO),
                    supply.consignmentFree().getOrDefault(m.getId(), BigDecimal.ZERO),
                    safety, scrapTotals.getOrDefault(m.getId(), BigDecimal.ZERO), qcDays));
        }
        return out;
    }

    /** 这几种料现有、在途、已申请多少，默认向谁买。 */
    @Transactional(readOnly = true)
    public List<MaterialNow> materialsNow(Collection<Long> itemIds) {
        MaterialSupply supply = materialSupply(lookup.itemMap());
        SupplierPicks picks = pickSuppliers(itemIds);
        return itemIds.stream().map(id -> {
            Long sid = picks.supplierOf().get(id);
            BigDecimal totalOnHand = supply.onHand().getOrDefault(id, BigDecimal.ZERO)
                    .add(supply.consignmentFree().getOrDefault(id, BigDecimal.ZERO));
            return new MaterialNow(id, totalOnHand, supply.quarantine().getOrDefault(id, BigDecimal.ZERO),
                    supply.onOrder().getOrDefault(id, BigDecimal.ZERO), supply.requested().getOrDefault(id, BigDecimal.ZERO),
                    supply.openNeed().getOrDefault(id, BigDecimal.ZERO), sid != null && picks.usable().getOrDefault(sid, false) ? sid : null);
        }).toList();
    }

    /** 分时段 MRP（时间栅格）：按周展开未来 N 周的期初库存、预计到货、毛需求、期末预计结存与建议下单日。 */
    @Transactional(readOnly = true)
    public List<TimePhasedMaterialRow> timePhasedMrp(TimePhasedReq req) {
        int weeks = req == null || req.weeks() == null ? 8 : req.weeks();
        LocalDate today = time.today();
        LocalDate horizonEnd = today.plusWeeks(weeks).minusDays(1);
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        MaterialSupply supply = materialSupply(im);

        // 1. 收集所有已计划未发料工单的按日毛需求（排除返工与已驳回）
        Map<Long, Map<Integer, BigDecimal>> weekDemand = new HashMap<>();
        List<MfgOrder> plannedMos = mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED)).stream()
                .filter(m -> !m.rework() && m.getApprovalStatus() != PoApproval.REJECTED)
                .toList();
        var factoryTerms = supplyTerms.ofItems(plannedMos.stream().map(MfgOrder::getFgItemId).distinct().toList());
        for (MfgOrder mo : plannedMos) {
            LocalDate needDate = needBy(mo.getPlannedDate(), factoryTerms.lead(mo.getFactoryId(), mo.getFgItemId()));
            int wi = weekIndex(today, needDate, weeks);
            List<BomLine> bom = OrderLines.of(mo, mo.getFormulaVersionId() == null ? master.bomLines(mo.getProductId())
                    : master.versionLines(mo.getFormulaVersionId()), im);
            for (BomLine b : bom) {
                if (mo.getMoType() == MoType.OWN || b.getSupplyMode() == SupplyMode.BRAND) {
                    BigDecimal q = grossWithScrap(b, mo.getPlannedQty());
                    weekDemand.computeIfAbsent(b.getItemId(), k -> new HashMap<>()).merge(wi, q, BigDecimal::add);
                }
            }
        }

        // 2. 叠加本次页面勾选的模拟计划行（默认落在第 0 周或按生产方周期倒推）
        if (req != null && req.lines() != null) {
            for (PlanLine l : req.lines()) {
                Item fg = im.get(l.fgItemId());
                if (fg == null || fg.getItemType() != ItemType.FG) {
                    continue;
                }
                boolean own = l.factoryId() != null && pm.get(l.factoryId()) != null
                        && pm.get(l.factoryId()).getKind() == PartnerKind.OWN_FACTORY;
                for (BomLine b : master.bomLines(fg.getId())) {
                    if (own || b.getSupplyMode() == SupplyMode.BRAND) {
                        BigDecimal q = grossWithScrap(b, l.qty());
                        weekDemand.computeIfAbsent(b.getItemId(), k -> new HashMap<>()).merge(0, q, BigDecimal::add);
                    }
                }
            }
        }

        // 3. 收集在途采购单的按周预计到货（优先 promisedDate → expectedDate → orderDate + leadDays → 第 0 周）
        Map<Long, Map<Integer, BigDecimal>> weekReceipts = new HashMap<>();
        List<PurchaseOrder> openPos = purchaseOrders.findByStatusIn(List.of(PoStatus.OPEN, PoStatus.PARTIAL)).stream()
                .filter(po -> po.getApprovalStatus() != PoApproval.REJECTED)
                .toList();
        if (!openPos.isEmpty()) {
            Map<Long, PurchaseOrder> poMap = openPos.stream().collect(Collectors.toMap(PurchaseOrder::getId, Function.identity()));
            for (PoLine pl : poLines.findByPoIdIn(poMap.keySet())) {
                BigDecimal rem = pl.remaining();
                if (rem.signum() <= 0) {
                    continue;
                }
                PurchaseOrder po = poMap.get(pl.getPoId());
                LocalDate eta = poEta(po);
                if (eta != null && eta.isAfter(horizonEnd)) {
                    continue;
                }
                int wi = weekIndex(today, eta, weeks);
                weekReceipts.computeIfAbsent(pl.getItemId(), k -> new HashMap<>()).merge(wi, rem, BigDecimal::add);
            }
        }

        // 4. 汇总涉及的物料，按周推演结存与缺口
        java.util.Set<Long> itemIds = new java.util.LinkedHashSet<>();
        itemIds.addAll(weekDemand.keySet());
        itemIds.addAll(weekReceipts.keySet());
        // 有设置安全库存的启用的原包材也纳入分时段检视
        im.values().stream()
                .filter(i -> i.isActive() && (i.getItemType() == ItemType.RM || i.getItemType() == ItemType.PK)
                        && i.getSafetyStock() != null && i.getSafetyStock().signum() > 0)
                .forEach(i -> itemIds.add(i.getId()));
        if (itemIds.isEmpty()) {
            return List.of();
        }

        SupplierPicks picks = pickSuppliers(itemIds);
        var terms = supplyTerms.ofItems(itemIds);
        List<TimePhasedMaterialRow> out = new ArrayList<>();
        for (Long id : itemIds) {
            Item m = im.get(id);
            if (m == null) {
                continue;
            }
            BigDecimal opening = supply.onHand().getOrDefault(id, BigDecimal.ZERO)
                    .add(supply.consignmentFree().getOrDefault(id, BigDecimal.ZERO))
                    .add(supply.quarantine().getOrDefault(id, BigDecimal.ZERO));
            BigDecimal safety = m.getSafetyStock() == null ? BigDecimal.ZERO : m.getSafetyStock().max(BigDecimal.ZERO);
            Long sid = picks.supplierOf().get(id);
            Partner sup = sid == null ? null : pm.get(sid);
            Integer baseLead = sid == null ? null : terms.lead(sid, id);
            // 没登记采购周期也没有检验周期的留空。不要写成嵌套三元：另一支是 int，null 会被拆箱报空指针
            int qcLead = Math.max(0, m.getQcLeadDays());
            Integer totalLead = null;
            if (baseLead != null || qcLead > 0) {
                totalLead = (baseLead == null ? 0 : baseLead) + qcLead;
            }

            BigDecimal running = opening;
            BigDecimal totalGross = BigDecimal.ZERO;
            BigDecimal totalReceipt = BigDecimal.ZERO;
            BigDecimal totalShort = BigDecimal.ZERO;
            LocalDate earliestOrder = null;
            List<TimeBucket> buckets = new ArrayList<>();
            Map<Integer, BigDecimal> dm = weekDemand.getOrDefault(id, Map.of());
            Map<Integer, BigDecimal> rm = weekReceipts.getOrDefault(id, Map.of());

            for (int w = 0; w < weeks; w++) {
                LocalDate ws = today.plusWeeks(w);
                LocalDate we = ws.plusDays(6);
                BigDecimal g = dm.getOrDefault(w, BigDecimal.ZERO);
                BigDecimal r = rm.getOrDefault(w, BigDecimal.ZERO);
                running = running.add(r).subtract(g);
                BigDecimal shortage = BigDecimal.ZERO;
                LocalDate orderDate = null;
                if (running.compareTo(safety) < 0) {
                    shortage = safety.subtract(running);
                    running = safety; // 假定该周补足缺口，避免后续周次重复累算
                    orderDate = totalLead == null ? ws : ws.minusDays(totalLead);
                    if (earliestOrder == null || orderDate.isBefore(earliestOrder)) {
                        earliestOrder = orderDate;
                    }
                }
                totalGross = totalGross.add(g);
                totalReceipt = totalReceipt.add(r);
                totalShort = totalShort.add(shortage);
                buckets.add(new TimeBucket("W" + (w + 1), ws, we, g, r, running, shortage, orderDate));
            }
            out.add(new TimePhasedMaterialRow(id, m.getCode(), m.getName(), m.getUnit(), m.getItemType().name(),
                    opening, safety, totalLead, totalGross, totalReceipt, totalShort, earliestOrder,
                    sup == null ? null : sup.getId(), sup == null ? null : sup.getName(), buckets));
        }
        out.sort(Comparator.comparing((TimePhasedMaterialRow r) -> r.totalShortage().signum() > 0 ? 0 : 1)
                .thenComparing(TimePhasedMaterialRow::code));
        return out;
    }

    private static int weekIndex(LocalDate today, LocalDate target, int weeks) {
        if (target == null || !target.isAfter(today)) {
            return 0;
        }
        long days = ChronoUnit.DAYS.between(today, target);
        int w = (int) (days / 7);
        return Math.min(weeks - 1, Math.max(0, w));
    }

    private static LocalDate poEta(PurchaseOrder po) {
        if (po == null) {
            return null;
        }
        return po.getPromisedDate() != null ? po.getPromisedDate() : po.getExpectedDate();
    }

    /** 品牌供料现有多少：已计划未发料的占用、自有仓已放行、受托厂可复用余料、待检和采购在途。 */
    private record MaterialSupply(Map<Long, BigDecimal> openNeed, Map<Long, BigDecimal> onHand,
                                  Map<Long, BigDecimal> consignmentFree, Map<Long, BigDecimal> quarantine,
                                  Map<Long, BigDecimal> onOrder, Map<Long, BigDecimal> requested) {

        BigDecimal have(Long itemId) {
            return onHand.getOrDefault(itemId, BigDecimal.ZERO)
                    .add(consignmentFree.getOrDefault(itemId, BigDecimal.ZERO))
                    .add(quarantine.getOrDefault(itemId, BigDecimal.ZERO))
                    .add(onOrder.getOrDefault(itemId, BigDecimal.ZERO));
        }

        BigDecimal free(Long itemId) {
            return have(itemId).subtract(openNeed.getOrDefault(itemId, BigDecimal.ZERO));
        }
    }

    private MaterialSupply materialSupply(Map<Long, Item> im) {
        // 已计划未发料的生产单还会占用品牌供料（排除返工与已驳回）
        Map<Long, BigDecimal> openNeed = new HashMap<>();
        for (MfgOrder m : mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED))) {
            if (m.rework() || m.getApprovalStatus() == PoApproval.REJECTED) {
                continue;
            }
            for (BomLine b : OrderLines.of(m, master.bomLines(m.getProductId()), im)) {
                if (m.getMoType() == MoType.OWN || b.getSupplyMode() == SupplyMode.BRAND) {
                    openNeed.merge(b.getItemId(), grossWithScrap(b, m.getPlannedQty()), BigDecimal::add);
                }
            }
        }

        Map<Long, Warehouse> wm = lookup.warehouseMap();
        List<Stock> rows = stocks.findByQtyGreaterThan(BigDecimal.ZERO);
        Map<Long, Batch> bm = batches.findAllById(rows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, BigDecimal> onHand = new HashMap<>();
        Map<Long, BigDecimal> quarantine = new HashMap<>();
        for (Stock s : rows) {
            if (wm.get(s.getWarehouseId()).getKind() != WarehouseKind.OWN) {
                continue;
            }
            if (ShelfLife.isExpired(bm.get(s.getBatchId()).getExpDate(), time.today())) {
                continue;
            }
            BatchStatus st = bm.get(s.getBatchId()).getStatus();
            if (st == BatchStatus.RELEASED) {
                onHand.merge(s.getItemId(), s.getQty(), BigDecimal::add);
            } else if (st == BatchStatus.QUARANTINE) {
                quarantine.merge(s.getItemId(), s.getQty(), BigDecimal::add);
            }
        }

        // 受托厂寄存仓可复用余料（与齐套预检口径对齐，防止重复采购）
        Map<Long, BigDecimal> consignmentFree = new HashMap<>();
        consignment.all().stream().filter(com.cosmetic.scm.production.ConsignmentStock.Line::reusable)
                .forEach(l -> consignmentFree.merge(l.item().getId(), l.free(), BigDecimal::add));

        return new MaterialSupply(openNeed, onHand, consignmentFree, quarantine, onOrder(), requestProgress.waitingByItem());
    }

    /** 采购在途：采购单还没收的（排除已驳回），加上供应商答应换、还没到的货。 */
    private Map<Long, BigDecimal> onOrder() {
        List<PurchaseOrder> open = purchaseOrders.findByStatusIn(List.of(PoStatus.OPEN, PoStatus.PARTIAL)).stream()
                .filter(po -> po.getApprovalStatus() != PoApproval.REJECTED)
                .toList();
        Map<Long, BigDecimal> out = new HashMap<>();
        if (!open.isEmpty()) {
            poLines.findByPoIdIn(ids(open)).forEach(l -> out.merge(l.getItemId(), l.remaining(), BigDecimal::add));
        }
        supplierReturns.replacementOnTheWay(com.cosmetic.scm.domain.SupplierReturnStatus.DONE)
                .forEach(x -> out.merge((Long) x[0], (BigDecimal) x[1], BigDecimal::add));
        return out;
    }

    /** 每种物料向谁买：有效协议价最低的 → 上次采购的 → 合格名录里的。 */
    private record SupplierPicks(Map<Long, Long> supplierOf, Map<Long, com.cosmetic.scm.sourcing.SupplierPrice> contracts, Map<Long, Boolean> usable,
                                 com.cosmetic.scm.approvedlist.ApprovedSources.Checker listed) {
    }

    private SupplierPicks pickSuppliers(Collection<Long> itemIds) {
        Map<Long, Long> lastSupplier = new HashMap<>();
        List<PurchaseOrder> recent = purchaseOrders.findTop300ByOrderByIdDesc();
        Map<Long, Long> supplierOfPo = recent.stream().collect(Collectors.toMap(PurchaseOrder::getId, PurchaseOrder::getSupplierId));
        if (!recent.isEmpty()) {
            poLines.findByPoIdIn(supplierOfPo.keySet()).stream()
                    .sorted((a, b) -> b.getPoId().compareTo(a.getPoId()))
                    .forEach(l -> lastSupplier.putIfAbsent(l.getItemId(), supplierOfPo.get(l.getPoId())));
        }
        Map<Long, Boolean> usable = master.listPartners().stream()
                .collect(Collectors.toMap(v -> v.id(), v -> v.usable()));

        LocalDate today = time.today();
        boolean requireListed = approvedSources.required();
        var listed = approvedSources.ofItems(itemIds);
        Map<Long, List<Long>> listedSuppliers = itemIds.stream().collect(Collectors.toMap(Function.identity(),
                id -> listed.suppliersOf(id).stream().filter(s -> usable.getOrDefault(s, false)).toList()));
        java.util.function.BiPredicate<Long, Long> pickable = (supplierId, itemId) -> {
            List<Long> in = listedSuppliers.getOrDefault(itemId, List.of());
            return in.isEmpty() ? !com.cosmetic.scm.domain.rules.ApprovedSourceRule.blocksOrder(listed.order(supplierId, itemId, null), requireListed)
                    : in.contains(supplierId);
        };
        Map<Long, com.cosmetic.scm.sourcing.SupplierPrice> bestContract = new HashMap<>();
        for (var sp : supplierPrices.findAllByOrderByIdDesc()) {
            if (!sp.isEffectiveOn(today) || !usable.getOrDefault(sp.getSupplierId(), false) || !pickable.test(sp.getSupplierId(), sp.getItemId())) {
                continue;
            }
            bestContract.merge(sp.getItemId(), sp,
                    (a, b) -> b.getUnitPrice().compareTo(a.getUnitPrice()) < 0 ? b : a);
        }
        Map<Long, Long> supplierOf = new HashMap<>();
        for (Long id : itemIds) {
            var cp = bestContract.get(id);
            Long last = lastSupplier.get(id);
            Long sid = cp != null ? cp.getSupplierId()
                    : last != null && pickable.test(last, id) ? last
                    : listedSuppliers.get(id).stream().findFirst().orElse(null);
            if (sid != null) {
                supplierOf.put(id, sid);
            }
        }
        return new SupplierPicks(supplierOf, bestContract, usable, listed);
    }

    /** 成品的备料周期：按补一次的量，现有和在途不够的品牌供料里最长的采购周期（含检验周期）。 */
    private final class MaterialLead {

        private final Map<Long, List<BomLine>> boms;
        private final MaterialSupply supply;
        private final Map<Long, Integer> leads = new HashMap<>();

        MaterialLead(List<Item> goods, Map<Long, Partner> pm) {
            Map<Long, Item> im = lookup.itemMap();
            boms = goods.stream().collect(Collectors.toMap(Item::getId, g -> master.bomLines(g.getId())));
            supply = materialSupply(im);
            List<Long> materials = boms.values().stream().flatMap(List::stream).map(BomLine::getItemId).distinct().toList();
            SupplierPicks picks = pickSuppliers(materials);
            var terms = supplyTerms.ofItems(materials);
            picks.supplierOf().forEach((item, supplier) -> {
                Integer lead = terms.lead(supplier, item);
                if (lead != null) {
                    Item m = im.get(item);
                    leads.put(item, lead + (m == null ? 0 : Math.max(0, m.getQcLeadDays())));
                }
            });
        }

        Integer of(Item fg, Partner factory, BigDecimal qty) {
            boolean own = factory.getKind() == PartnerKind.OWN_FACTORY;
            return boms.get(fg.getId()).stream().filter(b -> own || b.getSupplyMode() == SupplyMode.BRAND)
                    .filter(b -> leads.containsKey(b.getItemId()) && supply.free(b.getItemId()).compareTo(grossWithScrap(b, qty)) < 0)
                    .map(b -> leads.get(b.getItemId())).max(Integer::compare).orElse(null);
        }
    }

    private static String arrivalHint(LocalDate today, Integer leadDays, LocalDate plannedDate, Integer factoryLead) {
        if (leadDays == null) {
            return "";
        }
        LocalDate arrival = today.plusDays(leadDays);
        LocalDate needBy = needBy(plannedDate, factoryLead);
        return "，采购周期 " + leadDays + " 天，现在下单最快 " + arrival + " 到货"
                + (needBy != null && arrival.isAfter(needBy) ? "，赶不上计划日期 " + plannedDate + (factoryLead == null ? "" : "（还要生产 " + factoryLead + " 天）") : "");
    }

    public static LocalDate needBy(LocalDate plannedDate, Integer factoryLead) {
        return plannedDate == null ? null : plannedDate.minusDays(factoryLead == null ? 0 : factoryLead);
    }

    /** 批次效期桶：用于按工单计划日期校验物料是否会在开工前过期。 */
    private static final class BatchQty {
        final LocalDate expDate;
        BigDecimal remaining;

        BatchQty(LocalDate expDate, BigDecimal remaining) {
            this.expDate = expDate;
            this.remaining = remaining;
        }
    }

    /** 待发料生产/委托单齐套预检：按优先级与计划日期先后模拟占用可用库存，并校验在途 PO 交期及开工前效期。 */
    @Transactional(readOnly = true)
    public List<KittingOrderRow> kittingCheck() {
        List<MfgOrder> planned = new ArrayList<>(mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED)));
        planned.removeIf(m -> m.rework() || m.getApprovalStatus() == PoApproval.REJECTED);
        if (planned.isEmpty()) {
            return List.of();
        }
        planned.sort(Comparator.comparingInt(MfgOrder::getPriority)
                .thenComparing(MfgOrder::getPlannedDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(MfgOrder::getId));

        LocalDate today = time.today();
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        List<Stock> stockRows = stocks.findByQtyGreaterThan(BigDecimal.ZERO);
        Map<Long, Batch> bm = stockRows.isEmpty() ? Map.of()
                : batches.findAllById(stockRows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                        .collect(Collectors.toMap(Batch::getId, Function.identity()));
        // 按物料维护可用批次列表（按效期 FEFO 排序），支持针对不同 plannedDate 剔除将过期批次
        Map<Long, List<BatchQty>> availBatches = new HashMap<>();
        Map<Long, BigDecimal> quarantinePool = new HashMap<>();
        for (Stock s : stockRows) {
            if (wm.get(s.getWarehouseId()).getKind() != WarehouseKind.OWN) {
                continue;
            }
            Batch b = bm.get(s.getBatchId());
            if (b == null || ShelfLife.isExpired(b.getExpDate(), today)) {
                continue;
            }
            if (b.getStatus() == BatchStatus.RELEASED) {
                availBatches.computeIfAbsent(s.getItemId(), k -> new ArrayList<>())
                        .add(new BatchQty(b.getExpDate(), s.getQty()));
            } else if (b.getStatus() == BatchStatus.QUARANTINE) {
                quarantinePool.merge(s.getItemId(), s.getQty(), BigDecimal::add);
            }
        }
        availBatches.values().forEach(list -> list.sort(Comparator.comparing(x -> x.expDate, Comparator.nullsLast(Comparator.naturalOrder()))));

        Map<String, BigDecimal> leftoverPool = new HashMap<>();
        consignment.all().stream().filter(com.cosmetic.scm.production.ConsignmentStock.Line::reusable)
                .forEach(l -> leftoverPool.merge(l.factoryId() + "/" + l.item().getId(), l.free(), BigDecimal::add));

        // 统计在途采购单的最早预计到货日，用于比对 needBy
        Map<Long, LocalDate> earliestPoEtaMap = new HashMap<>();
        List<PurchaseOrder> openPos = purchaseOrders.findByStatusIn(List.of(PoStatus.OPEN, PoStatus.PARTIAL)).stream()
                .filter(po -> po.getApprovalStatus() != PoApproval.REJECTED)
                .toList();
        if (!openPos.isEmpty()) {
            Map<Long, PurchaseOrder> poMap = openPos.stream().collect(Collectors.toMap(PurchaseOrder::getId, Function.identity()));
            for (PoLine pl : poLines.findByPoIdIn(poMap.keySet())) {
                if (pl.remaining().signum() <= 0) {
                    continue;
                }
                LocalDate eta = poEta(poMap.get(pl.getPoId()));
                if (eta != null) {
                    earliestPoEtaMap.merge(pl.getItemId(), eta, (a, b) -> a.isBefore(b) ? a : b);
                }
            }
        }

        Map<Long, BigDecimal> onOrderPool = onOrder();
        Map<Long, BigDecimal> requested = requestProgress.waitingByItem();
        mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .filter(m -> m.bulk() && m.getApprovalStatus() != PoApproval.REJECTED)
                .forEach(m -> onOrderPool.merge(m.getFgItemId(), m.remainingQty(), BigDecimal::add));

        boolean leads = supplyTerms.anyLead();
        var factoryTerms = supplyTerms.ofItems(leads ? planned.stream().map(MfgOrder::getFgItemId).distinct().toList() : List.of());
        Map<Long, Integer> materialLeads = new HashMap<>();
        if (leads) {
            List<Long> materials = planned.stream().flatMap(m -> master.bomLines(m.getProductId()).stream()).map(BomLine::getItemId).distinct().toList();
            var materialTerms = supplyTerms.ofItems(materials);
            pickSuppliers(materials).supplierOf().forEach((item, supplier) -> {
                Integer base = materialTerms.lead(supplier, item);
                Item mi = im.get(item);
                if (base != null) {
                    materialLeads.put(item, base + (mi == null ? 0 : Math.max(0, mi.getQcLeadDays())));
                }
            });
        }

        List<KittingOrderRow> out = new ArrayList<>();
        for (MfgOrder mo : planned) {
            Item fg = im.get(mo.getFgItemId());
            Partner f = pm.get(mo.getFactoryId());
            Integer fLead = factoryTerms.lead(mo.getFactoryId(), mo.getFgItemId());
            LocalDate moNeedBy = needBy(mo.getPlannedDate(), fLead);
            LocalDate refDate = mo.getPlannedStartDate() != null ? mo.getPlannedStartDate()
                    : mo.getPlannedDate() != null ? mo.getPlannedDate() : today;
            List<BomLine> bom = OrderLines.of(mo, mo.getFormulaVersionId() == null ? master.bomLines(mo.getProductId())
                    : master.versionLines(mo.getFormulaVersionId()), im);
            int totalBrand = 0;
            int ready = 0;
            boolean needPo = false;
            boolean needBulk = false;
            List<KittingShortage> shortages = new ArrayList<>();
            for (BomLine l : bom) {
                SupplyMode mode = mo.getMoType() == MoType.OWN ? SupplyMode.BRAND : l.getSupplyMode();
                if (mode != SupplyMode.BRAND) {
                    continue;
                }
                totalBrand++;
                BigDecimal reqQty = grossWithScrap(l, mo.getPlannedQty());
                String leftoverKey = mo.getMoType() == MoType.OWN ? "" : mo.getFactoryId() + "/" + l.getItemId();
                BigDecimal leftover = leftoverPool.getOrDefault(leftoverKey, BigDecimal.ZERO).min(reqQty);
                leftoverPool.computeIfPresent(leftoverKey, (k, v) -> v.subtract(leftover));

                // 仅从在 refDate 当日仍未过期的批次中分配，并统计开工前将过期但今天未过期的数量
                BigDecimal needFromOwn = reqQty.subtract(leftover);
                BigDecimal fromOwn = BigDecimal.ZERO;
                BigDecimal expiringBeforePlan = BigDecimal.ZERO;
                for (BatchQty bq : availBatches.getOrDefault(l.getItemId(), List.of())) {
                    if (bq.remaining.signum() <= 0) {
                        continue;
                    }
                    if (ShelfLife.isExpired(bq.expDate, refDate)) {
                        expiringBeforePlan = expiringBeforePlan.add(bq.remaining);
                        continue;
                    }
                    if (needFromOwn.signum() > 0) {
                        BigDecimal take = bq.remaining.min(needFromOwn);
                        bq.remaining = bq.remaining.subtract(take);
                        fromOwn = fromOwn.add(take);
                        needFromOwn = needFromOwn.subtract(take);
                    }
                }

                BigDecimal alloc = leftover.add(fromOwn);
                if (alloc.compareTo(reqQty) >= 0) {
                    ready++;
                } else {
                    BigDecimal shortQty = reqQty.subtract(alloc);
                    BigDecimal qQty = quarantinePool.getOrDefault(l.getItemId(), BigDecimal.ZERO);
                    BigDecimal oQty = onOrderPool.getOrDefault(l.getItemId(), BigDecimal.ZERO);
                    BigDecimal useQuarantine = qQty.min(shortQty);
                    BigDecimal useOnOrder = oQty.min(shortQty.subtract(useQuarantine));
                    quarantinePool.put(l.getItemId(), qQty.subtract(useQuarantine));
                    onOrderPool.put(l.getItemId(), oQty.subtract(useOnOrder));
                    LocalDate poEta = earliestPoEtaMap.get(l.getItemId());
                    boolean bulk = l.getItemId().equals(mo.getBulkItemId());
                    boolean poLate = !bulk && useOnOrder.signum() > 0 && poEta != null && moNeedBy != null && poEta.isAfter(moNeedBy);
                    String hint;
                    if (qQty.compareTo(shortQty) >= 0) {
                        hint = "待检库存可补足（催检放行）";
                    } else if (qQty.add(oQty).compareTo(shortQty) >= 0) {
                        if (bulk) {
                            hint = "配制中的料体可补足（跟进配制单）";
                        } else if (poLate) {
                            hint = "在途采购预计 " + poEta + " 到货，晚于最晚齐料日 " + moNeedBy + "（需催货或改期）";
                        } else {
                            hint = "在途采购可补足（跟进到货）";
                        }
                    } else {
                        hint = bulk ? "料体不足，要再下配制单" : "库存与在途不足，需补采购"
                                + arrivalHint(today, materialLeads.get(l.getItemId()), mo.getPlannedDate(), fLead)
                                + (requested.getOrDefault(l.getItemId(), BigDecimal.ZERO).signum() > 0 ? "；已有采购申请，还没下单" : "");
                        needBulk |= bulk;
                        needPo |= !bulk;
                    }
                    if (expiringBeforePlan.signum() > 0) {
                        hint = hint + "；另有 " + expiringBeforePlan.stripTrailingZeros().toPlainString() + " 将在开工前过期";
                    }
                    Item mat = im.get(l.getItemId());
                    shortages.add(new KittingShortage(l.getItemId(), mat == null ? "-" : mat.getCode(),
                            mat == null ? "-" : mat.getName(), mat == null ? "" : mat.getUnit(),
                            reqQty, alloc, shortQty, qQty, oQty, hint, poEta, poLate, expiringBeforePlan));
                }
            }
            BigDecimal pct = totalBrand == 0 ? new BigDecimal("100.0")
                    : BigDecimal.valueOf(ready * 100L).divide(BigDecimal.valueOf(totalBrand), 1, RoundingMode.HALF_UP);
            String status = shortages.isEmpty() ? "READY" : needPo || needBulk ? "SHORTAGE" : "WAIT_INBOUND";
            String statusLabel = shortages.isEmpty() ? "已齐套" : needPo ? "缺料需采购" : needBulk ? "缺料体，需下配制单" : "待检/在途可补";
            out.add(new KittingOrderRow(mo.getId(), mo.getMoNo(), mo.getMoType(), mo.getMoType().getLabel(),
                    f == null ? "-" : f.getName(), mo.getFgItemId(), fg == null ? "-" : fg.getCode(),
                    fg == null ? "-" : fg.getName(), mo.getPlannedQty(), mo.getPlannedDate(),
                    totalBrand, ready, pct, status, statusLabel, shortages, moNeedBy, mo.getPriority()));
        }
        return out;
    }

    private static Collection<Long> ids(List<PurchaseOrder> list) {
        return list.stream().map(PurchaseOrder::getId).toList();
    }
}
