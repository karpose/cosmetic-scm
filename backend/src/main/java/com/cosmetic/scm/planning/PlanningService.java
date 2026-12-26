package com.cosmetic.scm.planning;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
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
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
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
 * 补货建议与需求预测（只读计算，不写库）。
 * 登记了周期的（{@link com.cosmetic.scm.sourcing.SupplyTerms}），成品的交付周期 = 生产方的周期 + 备料周期，没登记的用页面上填的天数。
 * 备料周期：按补一次的量，现有和在途的品牌供料不够的那几种里最长的采购周期。
 * 成品：按近 N 天出库算日均需求，用再订货点法给出建议生产 / 委托量（{@link Replenishment}）。
 * 物料：把计划生产量按 BOM 展开成品牌供料需求，加上已计划未发料的生产单需求，
 * 扣掉在库已放行、待检和未到货采购，得出净采购量，并带出上次采购的供应商。
 * 页面据此一键生成生产单 / 采购单草稿，走的仍是原有接口和全部校验。
 */
@Service
@RequiredArgsConstructor
public class PlanningService {

    /** 成品默认按 100 件取整；包材按 1 个取整；原料保留 4 位小数。 */
    private static final BigDecimal FG_LOT = new BigDecimal("100");
    private static final double NEAR_EXPIRY = 0.5;
    private static final int FORECAST_MONTHS = 3;

    private final SalesOrderRepository salesOrders;
    private final SoLineRepository soLines;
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
    private final TimeProvider time;

    /** useForecast：按未来 3 个月的预测算日均，而不是观察期的历史平均。 */
    public record PlanParams(@Min(7) @Max(365) int windowDays, @Min(0) @Max(180) int leadDays,
                             @Min(0) @Max(180) int safetyDays, @Min(0) @Max(365) int coverDays, boolean useForecast) {

        public PlanParams(int windowDays, int leadDays, int safetyDays, int coverDays) {
            this(windowDays, leadDays, safetyDays, coverDays, false);
        }
    }

    public record MonthQty(String month, BigDecimal qty) {
    }

    /**
     * leadDays：算再订货点用的天数；登记了生产方周期的是 factoryLeadDays + materialLeadDays，否则是页面上填的。
     * need：按起订量和倍数取整之前要补的数量。coverAfterDays：按建议量补完以后够卖多少天。
     */
    public record FgRow(Long itemId, String code, String name, String unit, BigDecimal shipped, List<MonthQty> monthly,
                        BigDecimal dailyDemand, BigDecimal available, BigDecimal nearExpiry, BigDecimal pendingRelease,
                        BigDecimal wip, BigDecimal projected, BigDecimal safetyStock, BigDecimal reorderPoint,
                        Integer daysOfSupply, boolean belowReorderPoint, BigDecimal suggested, Long factoryId,
                        String factoryName, BigDecimal unitCost, BigDecimal listPrice, List<MonthQty> forecast,
                        String forecastMethod, BigDecimal forecastDaily,
                        int leadDays, Integer factoryLeadDays, Integer materialLeadDays, BigDecimal need,
                        BigDecimal minOrderQty, BigDecimal orderMultiple, Integer coverAfterDays) {
    }

    public record PlanLine(@NotNull Long fgItemId, @NotNull @Positive BigDecimal qty, Long factoryId) {
    }

    public record MaterialReq(@NotEmpty(message = "请至少选择一个成品") @Valid List<PlanLine> lines) {
    }

    /** requested：已申请还没下采购单的，算净需求时已经扣掉。 */
    public record MaterialRow(Long itemId, String code, String name, String unit, String itemType, BigDecimal gross,
                              BigDecimal openOrders, BigDecimal onHand, BigDecimal quarantine, BigDecimal onOrder,
                              BigDecimal suggested, Long supplierId, String supplierName, boolean supplierUsable,
                              List<String> usedBy, BigDecimal unitCost,
                              BigDecimal contractPrice, BigDecimal contractTaxRate, String sourceNote,
                              BigDecimal need, Integer leadDays, BigDecimal minOrderQty, BigDecimal orderMultiple, BigDecimal requested) {
    }

    /** 一种料现在的情况，提采购申请和转采购单时看。requested：已申请还没下单；reserved：已计划还没发料的占用。 */
    public record MaterialNow(Long itemId, BigDecimal onHand, BigDecimal quarantine, BigDecimal onOrder, BigDecimal requested, BigDecimal reserved,
                              Long supplierId) {
    }

    public record KittingShortage(Long itemId, String itemCode, String itemName, String unit,
                                  BigDecimal requiredQty, BigDecimal allocatedQty, BigDecimal shortQty,
                                  BigDecimal quarantineQty, BigDecimal onOrderQty, String supplyHint) {
    }

    /** needBy：物料最晚哪天要到，计划日期减去登记的生产周期；没登记周期的就是计划日期。 */
    public record KittingOrderRow(Long moId, String moNo, MoType moType, String moTypeLabel,
                                  String factoryName, Long fgItemId, String fgCode, String fgName,
                                  BigDecimal plannedQty, LocalDate plannedDate,
                                  int totalBrandItems, int readyItems, BigDecimal kittingPct,
                                  String status, String statusLabel, List<KittingShortage> shortages, LocalDate needBy) {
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

        // 退货不算需求，否则退回的大单会抬高日均、多补货。召回回收的不扣：那批货确实卖掉了，是质量问题，不代表需求少了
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
            // 过期的不能再卖，算成可用会少补货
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

        // 在制：已计划、已发料的生产 / 委托单；默认生产方取最近一次的
        Map<Long, BigDecimal> wip = mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream().filter(m -> !m.bulk())
                .collect(Collectors.toMap(MfgOrder::getFgItemId, MfgOrder::remainingQty, BigDecimal::add));
        Map<Long, Long> lastFactory = new HashMap<>();
        for (MfgOrder m : mfgOrders.findTop300ByOrderByIdDesc()) {
            // 分段委托的两家都不做全部工序，不能当默认的生产方
            if (!m.bulk() && !m.filling()) {
                lastFactory.putIfAbsent(m.getFgItemId(), m.getFactoryId());
            }
        }
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, BigDecimal> cost = master.unitCosts();
        // 自有生产关着时不建议自有工厂，照着建单会被拦下
        boolean ownOn = ownProduction.current().isEnabled();
        if (!ownOn) {
            lastFactory.values().removeIf(id -> pm.get(id).getKind() == PartnerKind.OWN_FACTORY);
        }

        List<Item> goods = lookup.itemMap().values().stream().filter(i -> i.getItemType() == ItemType.FG && i.isActive())
                .sorted((a, b) -> a.getCode().compareTo(b.getCode())).toList();
        var terms = supplyTerms.ofItems(goods.stream().map(Item::getId).toList());
        // 没做过的成品，只有一家登记了周期或起订量的，就用那一家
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
            BigDecimal inPipe = pending.getOrDefault(id, BigDecimal.ZERO).add(wip.getOrDefault(id, BigDecimal.ZERO));
            DemandForecast.Result fc = DemandForecast.forecast(history(monthly.getOrDefault(id, Map.of()), thisMonth), FORECAST_MONTHS);
            BigDecimal fcDaily = fc.next().stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(daysIn(thisMonth, FORECAST_MONTHS)), 4, RoundingMode.HALF_UP);
            Partner f = pm.get(lastFactory.get(id));
            var term = f == null ? null : terms.of(f.getId(), id);
            OrderLot lot = (term == null ? OrderLot.ANY : term.lot()).orMultiple(FG_LOT);
            // 没有历史时没有预测可用，仍按观察期（结果就是不建议补货）
            BigDecimal net = shipped.getOrDefault(id, BigDecimal.ZERO).subtract(returned.getOrDefault(id, BigDecimal.ZERO)).max(BigDecimal.ZERO);
            java.util.function.Function<Replenishment.Params, Replenishment.Result> calc = x -> params.useForecast() && fc.method() != DemandForecast.Method.NONE
                    ? Replenishment.calcFromDaily(fcDaily, available.getOrDefault(id, BigDecimal.ZERO), inPipe, x, lot)
                    : Replenishment.calc(net, available.getOrDefault(id, BigDecimal.ZERO), inPipe, x, lot);
            Integer factoryLead = term == null ? null : term.getLeadDays();
            Integer prepLead = factoryLead == null ? null
                    : materialLead.of(fg, f, lot.roundUp(calc.apply(p).dailyDemand().multiply(BigDecimal.valueOf(Math.max(1, p.coverDays())))));
            int leadDays = factoryLead == null ? p.leadDays() : factoryLead + (prepLead == null ? 0 : prepLead);
            Replenishment.Result r = calc.apply(new Replenishment.Params(p.windowDays(), leadDays, p.safetyDays(), p.coverDays()));
            List<MonthQty> forecast = new ArrayList<>();
            for (int i = 0; i < fc.next().size(); i++) {
                forecast.add(new MonthQty(thisMonth.plusMonths(i).toString(), fc.next().get(i)));
            }
            List<MonthQty> months = new ArrayList<>();
            for (int i = 2; i >= 0; i--) {
                YearMonth ym = thisMonth.minusMonths(i);
                months.add(new MonthQty(ym.toString(), monthly.getOrDefault(id, Map.of()).getOrDefault(ym, BigDecimal.ZERO).max(BigDecimal.ZERO)));
            }
            Integer coverAfter = r.dailyDemand().signum() == 0 ? null
                    : r.projected().add(r.suggested()).divide(r.dailyDemand(), 0, RoundingMode.DOWN).intValue();
            out.add(new FgRow(id, fg.getCode(), fg.getName(), fg.getUnit(), shipped.getOrDefault(id, BigDecimal.ZERO),
                    months, r.dailyDemand(), available.getOrDefault(id, BigDecimal.ZERO),
                    nearExpiry.getOrDefault(id, BigDecimal.ZERO), pending.getOrDefault(id, BigDecimal.ZERO),
                    wip.getOrDefault(id, BigDecimal.ZERO), r.projected(), r.safetyStock(), r.reorderPoint(),
                    r.daysOfSupply(), r.belowReorderPoint(), r.suggested(), f == null ? null : f.getId(),
                    f == null ? null : f.getName(), cost.get(id), fg.getListPrice(), forecast, fc.method().getLabel(), fcDaily,
                    leadDays, factoryLead, prepLead, r.need(), term == null ? null : term.getMinOrderQty(),
                    term == null ? null : term.getOrderMultiple(), coverAfter));
        }
        return out;
    }

    /** 从首次出库到上个完整自然月的月度出库量（旧 → 新）。当月还没过完，不算。 */
    private static List<BigDecimal> history(Map<YearMonth, BigDecimal> months, YearMonth thisMonth) {
        YearMonth first = months.keySet().stream().filter(m -> m.isBefore(thisMonth)).min(YearMonth::compareTo).orElse(null);
        List<BigDecimal> out = new ArrayList<>();
        if (first != null) {
            for (YearMonth m = first; m.isBefore(thisMonth); m = m.plusMonths(1)) {
                // 退货比当月出库多时算 0，不能是负的需求
                out.add(months.getOrDefault(m, BigDecimal.ZERO).max(BigDecimal.ZERO));
            }
        }
        return out;
    }

    private static long daysIn(YearMonth start, int months) {
        return java.time.temporal.ChronoUnit.DAYS.between(start.atDay(1), start.plusMonths(months).atDay(1));
    }

    // ---------- 物料 ----------

    @Transactional(readOnly = true)
    public List<MaterialRow> materials(MaterialReq req) {
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, BigDecimal> gross = new LinkedHashMap<>();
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
                    gross.merge(b.getItemId(), b.getQtyPer().multiply(l.qty()).setScale(4, RoundingMode.UP), BigDecimal::add);
                    usedBy.computeIfAbsent(b.getItemId(), k -> new ArrayList<>())
                            .add(fg.getName() + " × " + l.qty().stripTrailingZeros().toPlainString());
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
            BigDecimal need = e.getValue().add(supply.openNeed().getOrDefault(m.getId(), BigDecimal.ZERO)).subtract(supply.have(m.getId()))
                    .subtract(supply.requested().getOrDefault(m.getId(), BigDecimal.ZERO)).max(BigDecimal.ZERO);
            var cp = picks.contracts().get(m.getId());
            Long sid = picks.supplierOf().get(m.getId());
            var term = sid == null ? null : terms.of(sid, m.getId());
            OrderLot lot = (term == null ? OrderLot.ANY : term.lot()).orMultiple(m.getItemType() == ItemType.PK ? BigDecimal.ONE : null);
            Partner sup = sid == null ? null : pm.get(sid);
            String sourceNote = sup == null ? null
                    : picks.listed().text(picks.listed().order(sid, m.getId(), null), sup.getName(), m.getName(), sid, m.getId(), null);
            out.add(new MaterialRow(m.getId(), m.getCode(), m.getName(), m.getUnit(), m.getItemType().name(), e.getValue(),
                    supply.openNeed().getOrDefault(m.getId(), BigDecimal.ZERO), supply.onHand().getOrDefault(m.getId(), BigDecimal.ZERO),
                    supply.quarantine().getOrDefault(m.getId(), BigDecimal.ZERO), supply.onOrder().getOrDefault(m.getId(), BigDecimal.ZERO),
                    lot.roundUp(need), sup == null ? null : sup.getId(),
                    sup == null ? null : sup.getName(), sup != null && picks.usable().getOrDefault(sup.getId(), false),
                    usedBy.getOrDefault(m.getId(), List.of()), m.getStdCost(),
                    showPrice && cp != null ? cp.getUnitPrice() : null,
                    showPrice && cp != null ? cp.getTaxRate() : null, sourceNote,
                    need, term == null ? null : term.getLeadDays(), term == null ? null : term.getMinOrderQty(), term == null ? null : term.getOrderMultiple(),
                    supply.requested().getOrDefault(m.getId(), BigDecimal.ZERO)));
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
            return new MaterialNow(id, supply.onHand().getOrDefault(id, BigDecimal.ZERO), supply.quarantine().getOrDefault(id, BigDecimal.ZERO),
                    supply.onOrder().getOrDefault(id, BigDecimal.ZERO), supply.requested().getOrDefault(id, BigDecimal.ZERO),
                    supply.openNeed().getOrDefault(id, BigDecimal.ZERO), sid != null && picks.usable().getOrDefault(sid, false) ? sid : null);
        }).toList();
    }

    /** 品牌供料现有多少：已计划未发料的占用、自有仓已放行、待检和采购在途。已申请没下单的另列：还没向供应商订，备料周期不能当成已经在途。 */
    private record MaterialSupply(Map<Long, BigDecimal> openNeed, Map<Long, BigDecimal> onHand, Map<Long, BigDecimal> quarantine, Map<Long, BigDecimal> onOrder,
                                  Map<Long, BigDecimal> requested) {

        BigDecimal have(Long itemId) {
            return onHand.getOrDefault(itemId, BigDecimal.ZERO).add(quarantine.getOrDefault(itemId, BigDecimal.ZERO)).add(onOrder.getOrDefault(itemId, BigDecimal.ZERO));
        }

        BigDecimal free(Long itemId) {
            return have(itemId).subtract(openNeed.getOrDefault(itemId, BigDecimal.ZERO));
        }
    }

    private MaterialSupply materialSupply(Map<Long, Item> im) {
        // 已计划未发料的生产单还会占用品牌供料
        Map<Long, BigDecimal> openNeed = new HashMap<>();
        for (MfgOrder m : mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED))) {
            if (m.rework()) {
                continue; // 返工用的是原来那批成品，不按配方备料
            }
            for (BomLine b : OrderLines.of(m, master.bomLines(m.getProductId()), im)) {
                if (m.getMoType() == MoType.OWN || b.getSupplyMode() == SupplyMode.BRAND) {
                    openNeed.merge(b.getItemId(), b.getQtyPer().multiply(m.getPlannedQty()).setScale(4, RoundingMode.UP),
                            BigDecimal::add);
                }
            }
        }

        // 可用：自有仓已放行 + 待检（收货后很快放行）+ 未到货采购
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
            // 过期的不能发料，算成可用会少采购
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
        return new MaterialSupply(openNeed, onHand, quarantine, onOrder(), requestProgress.waitingByItem());
    }

    /** 采购在途：采购单还没收的，加上供应商答应换、还没到的货。 */
    private Map<Long, BigDecimal> onOrder() {
        List<PurchaseOrder> open = purchaseOrders.findByStatusIn(List.of(PoStatus.OPEN, PoStatus.PARTIAL));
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
        // 上次采购的供应商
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

        // 联动当日有效协议价：优先推荐价格最低且资质可用的协议价供应商（仅价格权限角色可见协议单价）
        LocalDate today = time.today();
        // 合格名录：不能下单的来源不推荐；名录里有这种物料的，只在名录内的供应商里选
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

    /** 成品的备料周期：按补一次的量，现有和在途不够的品牌供料里最长的采购周期。几个成品抢同一种料时不互相扣。 */
    private final class MaterialLead {

        private final Map<Long, List<BomLine>> boms;
        private final MaterialSupply supply;
        private final Map<Long, Integer> leads = new HashMap<>();

        MaterialLead(List<Item> goods, Map<Long, Partner> pm) {
            boms = goods.stream().collect(Collectors.toMap(Item::getId, g -> master.bomLines(g.getId())));
            supply = materialSupply(lookup.itemMap());
            List<Long> materials = boms.values().stream().flatMap(List::stream).map(BomLine::getItemId).distinct().toList();
            SupplierPicks picks = pickSuppliers(materials);
            var terms = supplyTerms.ofItems(materials);
            picks.supplierOf().forEach((item, supplier) -> {
                Integer lead = terms.lead(supplier, item);
                if (lead != null) {
                    leads.put(item, lead);
                }
            });
        }

        /** 都够或没登记时为 null。 */
        Integer of(Item fg, Partner factory, BigDecimal qty) {
            boolean own = factory.getKind() == PartnerKind.OWN_FACTORY;
            return boms.get(fg.getId()).stream().filter(b -> own || b.getSupplyMode() == SupplyMode.BRAND)
                    .filter(b -> leads.containsKey(b.getItemId()) && supply.free(b.getItemId()).compareTo(b.getQtyPer().multiply(qty)) < 0)
                    .map(b -> leads.get(b.getItemId())).max(Integer::compare).orElse(null);
        }
    }

    /** 现在下单最快哪天到货，赶不赶得上。没登记采购周期的不提示。 */
    private static String arrivalHint(LocalDate today, Integer leadDays, LocalDate plannedDate, Integer factoryLead) {
        if (leadDays == null) {
            return "";
        }
        LocalDate arrival = today.plusDays(leadDays);
        LocalDate needBy = needBy(plannedDate, factoryLead);
        return "，采购周期 " + leadDays + " 天，现在下单最快 " + arrival + " 到货"
                + (needBy != null && arrival.isAfter(needBy) ? "，赶不上计划日期 " + plannedDate + (factoryLead == null ? "" : "（还要生产 " + factoryLead + " 天）") : "");
    }

    private static LocalDate needBy(LocalDate plannedDate, Integer factoryLead) {
        return plannedDate == null ? null : plannedDate.minusDays(factoryLead == null ? 0 : factoryLead);
    }

    /** 待发料生产/委托单齐套预检：按计划日期先后模拟占用自有仓可用库存，缺口依次占用待检和在途，展示本行占用前的余量。 */
    @Transactional(readOnly = true)
    public List<KittingOrderRow> kittingCheck() {
        List<MfgOrder> planned = new ArrayList<>(mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED)));
        planned.removeIf(MfgOrder::rework);
        if (planned.isEmpty()) {
            return List.of();
        }
        planned.sort(java.util.Comparator.comparing(MfgOrder::getPlannedDate, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(MfgOrder::getId));

        LocalDate today = time.today();
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        List<Stock> stockRows = stocks.findByQtyGreaterThan(BigDecimal.ZERO);
        Map<Long, Batch> bm = stockRows.isEmpty() ? Map.of()
                : batches.findAllById(stockRows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                        .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, BigDecimal> availPool = new HashMap<>();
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
                availPool.merge(s.getItemId(), s.getQty(), BigDecimal::add);
            } else if (b.getStatus() == BatchStatus.QUARANTINE) {
                quarantinePool.merge(s.getItemId(), s.getQty(), BigDecimal::add);
            }
        }
        // 受托厂手里能直接用的余料：发料时先用它，只给这家受托厂的单子
        Map<String, BigDecimal> leftoverPool = new HashMap<>();
        consignment.all().stream().filter(com.cosmetic.scm.production.ConsignmentStock.Line::reusable)
                .forEach(l -> leftoverPool.merge(l.factoryId() + "/" + l.item().getId(), l.free(), BigDecimal::add));
        Map<Long, BigDecimal> onOrderPool = onOrder();
        Map<Long, BigDecimal> requested = requestProgress.waitingByItem();

        // 料体不采购，在途的是还没做完的配制单
        mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream().filter(MfgOrder::bulk)
                .forEach(m -> onOrderPool.merge(m.getFgItemId(), m.remainingQty(), BigDecimal::add));

        // 要补采购的按登记的周期算最快哪天到货，和计划日期减去生产周期比
        boolean leads = supplyTerms.anyLead();
        var factoryTerms = supplyTerms.ofItems(leads ? planned.stream().map(MfgOrder::getFgItemId).distinct().toList() : List.of());
        Map<Long, Integer> materialLeads = new HashMap<>();
        if (leads) {
            List<Long> materials = planned.stream().flatMap(m -> master.bomLines(m.getProductId()).stream()).map(BomLine::getItemId).distinct().toList();
            var materialTerms = supplyTerms.ofItems(materials);
            pickSuppliers(materials).supplierOf().forEach((item, supplier) -> materialLeads.put(item, materialTerms.lead(supplier, item)));
        }

        List<KittingOrderRow> out = new ArrayList<>();
        for (MfgOrder mo : planned) {
            Item fg = im.get(mo.getFgItemId());
            Partner f = pm.get(mo.getFactoryId());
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
                BigDecimal reqQty = l.getQtyPer().multiply(mo.getPlannedQty()).setScale(4, RoundingMode.UP);
                BigDecimal avail = availPool.getOrDefault(l.getItemId(), BigDecimal.ZERO);
                String leftoverKey = mo.getMoType() == MoType.OWN ? "" : mo.getFactoryId() + "/" + l.getItemId();
                BigDecimal leftover = leftoverPool.getOrDefault(leftoverKey, BigDecimal.ZERO).min(reqQty);
                leftoverPool.computeIfPresent(leftoverKey, (k, v) -> v.subtract(leftover));
                BigDecimal fromOwn = avail.min(reqQty.subtract(leftover));
                availPool.put(l.getItemId(), avail.subtract(fromOwn));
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
                    String hint;
                    boolean bulk = l.getItemId().equals(mo.getBulkItemId());
                    if (qQty.compareTo(shortQty) >= 0) {
                        hint = "待检库存可补足（催检放行）";
                    } else if (qQty.add(oQty).compareTo(shortQty) >= 0) {
                        hint = bulk ? "配制中的料体可补足（跟进配制单）" : "在途采购可补足（跟进到货）";
                    } else {
                        hint = bulk ? "料体不足，要再下配制单" : "库存与在途不足，需补采购"
                                + arrivalHint(today, materialLeads.get(l.getItemId()), mo.getPlannedDate(), factoryTerms.lead(mo.getFactoryId(), mo.getFgItemId()))
                                + (requested.getOrDefault(l.getItemId(), BigDecimal.ZERO).signum() > 0 ? "；已有采购申请，还没下单" : "");
                        needBulk |= bulk;
                        needPo |= !bulk;
                    }
                    Item mat = im.get(l.getItemId());
                    shortages.add(new KittingShortage(l.getItemId(), mat == null ? "-" : mat.getCode(),
                            mat == null ? "-" : mat.getName(), mat == null ? "" : mat.getUnit(),
                            reqQty, alloc, shortQty, qQty, oQty, hint));
                }
            }
            BigDecimal pct = totalBrand == 0 ? new BigDecimal("100.0")
                    : BigDecimal.valueOf(ready * 100L).divide(BigDecimal.valueOf(totalBrand), 1, RoundingMode.HALF_UP);
            String status = shortages.isEmpty() ? "READY" : needPo || needBulk ? "SHORTAGE" : "WAIT_INBOUND";
            String statusLabel = shortages.isEmpty() ? "已齐套" : needPo ? "缺料需采购" : needBulk ? "缺料体，需下配制单" : "待检/在途可补";
            out.add(new KittingOrderRow(mo.getId(), mo.getMoNo(), mo.getMoType(), mo.getMoType().getLabel(),
                    f == null ? "-" : f.getName(), mo.getFgItemId(), fg == null ? "-" : fg.getCode(),
                    fg == null ? "-" : fg.getName(), mo.getPlannedQty(), mo.getPlannedDate(),
                    totalBrand, ready, pct, status, statusLabel, shortages, needBy(mo.getPlannedDate(), factoryTerms.lead(mo.getFactoryId(), mo.getFgItemId()))));
        }
        return out;
    }

    private static Collection<Long> ids(List<PurchaseOrder> list) {
        return list.stream().map(PurchaseOrder::getId).toList();
    }
}
