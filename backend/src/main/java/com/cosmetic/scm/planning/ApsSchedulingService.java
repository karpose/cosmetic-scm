package com.cosmetic.scm.planning;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.ShortCache;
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
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.mes.WorkArea;
import com.cosmetic.scm.mes.WorkAreaRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 轻量化 APS（有限产能排程与 ATP/CTP 交期承诺）：
 * 1. 按生产区域（自有）与受托厂（OEM）核算每日产能负荷、产线重叠冲突与超载预警；
 * 2. 支持单工单排程调整（开工日、完工日、生产区域、优先级、排程冻结锁）；
 * 3. 支持有限产能自动顺排（预览 / 提交），考虑日产能上限与换产清场耗时；
 * 4. 支持按效期门槛计算成品 ATP（可用库存承诺）与 CTP（产能+周期承诺交期）。
 */
@Service
@RequiredArgsConstructor
public class ApsSchedulingService {

    private final MfgOrderRepository mfgOrders;
    private final WorkAreaRepository workAreas;
    private final MasterLookup lookup;
    private final com.cosmetic.scm.sourcing.SupplyTerms supplyTerms;
    private final StockRepository stocks;
    private final BatchRepository batches;
    private final DealerOrderRepository dealerOrders;
    private final DealerOrderLineRepository dealerOrderLines;
    private final PlanningService planning;
    private final AuditService audit;
    private final ShortCache cache;
    private final TimeProvider time;

    public record ScheduleOrderRow(Long moId, String moNo, MoType moType, String moTypeLabel, MoStatus status,
                                   String statusLabel, Long factoryId, String factoryName, Long workAreaId,
                                   String workAreaName, Long fgItemId, String fgCode, String fgName,
                                   BigDecimal plannedQty, BigDecimal remainingQty, LocalDate plannedStartDate,
                                   LocalDate plannedDate, int durationDays, int priority, boolean scheduleLocked,
                                   BigDecimal resourceDailyCapacity, boolean overloaded, boolean areaConflict) {
    }

    public record ResourceDayLoad(LocalDate date, BigDecimal scheduledQty, BigDecimal capacity,
                                  BigDecimal loadPct, boolean overloaded, boolean conflict, List<String> moNos) {
    }

    public record ResourceLoadRow(String resourceType, Long resourceId, String resourceName,
                                  BigDecimal dailyCapacity, BigDecimal changeoverHours,
                                  int openMoCount, int overloadedDays, int conflictDays,
                                  List<ResourceDayLoad> days) {
    }

    public record BoardSummary(int totalOpenMos, int ownOpenMos, int oemOpenMos, int unassignedWorkAreaMos,
                               int overloadedDays, int conflictDays, int lockedMos) {
    }

    public record ApsBoard(LocalDate from, LocalDate to, BoardSummary summary,
                           List<ScheduleOrderRow> orders, List<ResourceLoadRow> resources) {
    }

    public record ScheduleReq(LocalDate plannedStartDate,
                              @NotNull(message = "请填写计划完工日期") LocalDate plannedDate,
                              Long workAreaId,
                              @Min(1) @Max(100) Integer priority,
                              Boolean scheduleLocked) {
    }

    public record AutoScheduleReq(boolean apply, LocalDate startFrom) {
    }

    public record AutoScheduleMove(Long moId, String moNo, String fgName, String resourceName, int priority,
                                   LocalDate oldStart, LocalDate oldEnd, LocalDate newStart, LocalDate newEnd,
                                   boolean changed, String note) {
    }

    public record AutoScheduleResult(boolean applied, int evaluatedCount, int changedCount,
                                     List<AutoScheduleMove> moves) {
    }

    public record AtpResult(Long itemId, String code, String name, String unit, BigDecimal requestedQty,
                            Integer minShelfPct, BigDecimal sellableStock, BigDecimal firmDemand,
                            BigDecimal netAvailable, BigDecimal wipQty, BigDecimal shortQty,
                            boolean immediateAtp, LocalDate earliestPromiseDate, String basis, String detail) {
    }

    @Transactional(readOnly = true)
    public ApsBoard board(int horizonDays) {
        int days = Math.max(7, Math.min(60, horizonDays));
        LocalDate from = time.today();
        LocalDate to = from.plusDays(days - 1L);

        List<MfgOrder> open = mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .filter(m -> m.getApprovalStatus() != PoApproval.REJECTED)
                .sorted(Comparator.comparingInt(MfgOrder::getPriority)
                        .thenComparing(MfgOrder::getPlannedDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(MfgOrder::getId))
                .toList();

        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, WorkArea> wam = workAreas.findAll().stream().collect(Collectors.toMap(WorkArea::getId, Function.identity()));
        var terms = supplyTerms.ofItems(open.stream().map(MfgOrder::getFgItemId).distinct().toList());

        // 计算每张工单的起止日期与每日占用资源
        Map<String, Map<LocalDate, BigDecimal>> loadQty = new HashMap<>();
        Map<String, Map<LocalDate, List<String>>> loadMos = new HashMap<>();
        Map<String, BigDecimal> capMap = new LinkedHashMap<>();
        Map<String, BigDecimal> changeoverMap = new HashMap<>();
        Map<String, String> nameMap = new LinkedHashMap<>();
        Map<String, Integer> moCountMap = new HashMap<>();

        // 先注册所有启用的自有生产区域和有在制单的受托厂
        for (WorkArea wa : workAreas.findAllByOrderByName()) {
            if (!wa.isActive()) {
                continue;
            }
            String key = "WORK_AREA:" + wa.getId();
            nameMap.put(key, "产线 · " + wa.getName());
            capMap.put(key, wa.getDailyCapacity());
            changeoverMap.put(key, wa.getChangeoverHours() == null ? BigDecimal.ZERO : wa.getChangeoverHours());
        }

        List<ScheduleOrderRow> rawRows = new ArrayList<>();
        for (MfgOrder mo : open) {
            Partner f = pm.get(mo.getFactoryId());
            WorkArea wa = mo.getWorkAreaId() == null ? null : wam.get(mo.getWorkAreaId());
            Item fg = im.get(mo.getFgItemId());
            BigDecimal rem = mo.remainingQty();
            BigDecimal cap = mo.getMoType() == MoType.OWN
                    ? (wa != null && wa.getDailyCapacity() != null ? wa.getDailyCapacity() : f == null ? null : f.getDailyCapacity())
                    : (f == null ? null : f.getDailyCapacity());
            Integer lead = terms.lead(mo.getFactoryId(), mo.getFgItemId());
            LocalDate end = mo.getPlannedDate() == null ? from : mo.getPlannedDate();
            int dur = durationDays(rem, cap, lead);
            LocalDate start = mo.getPlannedStartDate() != null ? mo.getPlannedStartDate() : end.minusDays(Math.max(0, dur - 1));
            if (start.isAfter(end)) {
                start = end;
            }
            int span = (int) ChronoUnit.DAYS.between(start, end) + 1;
            BigDecimal perDay = rem.divide(BigDecimal.valueOf(Math.max(1, span)), 2, RoundingMode.HALF_UP);

            String resKey;
            if (mo.getMoType() == MoType.OWN && wa != null) {
                resKey = "WORK_AREA:" + wa.getId();
                nameMap.putIfAbsent(resKey, "产线 · " + wa.getName());
                capMap.putIfAbsent(resKey, wa.getDailyCapacity());
                changeoverMap.putIfAbsent(resKey, wa.getChangeoverHours() == null ? BigDecimal.ZERO : wa.getChangeoverHours());
            } else {
                resKey = "FACTORY:" + mo.getFactoryId();
                nameMap.putIfAbsent(resKey, (mo.getMoType() == MoType.OWN ? "自有厂 · " : "OEM · ") + (f == null ? "#" + mo.getFactoryId() : f.getName()));
                capMap.putIfAbsent(resKey, f == null ? null : f.getDailyCapacity());
                changeoverMap.putIfAbsent(resKey, BigDecimal.ZERO);
            }
            moCountMap.merge(resKey, 1, Integer::sum);

            for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
                if (d.isBefore(from) || d.isAfter(to)) {
                    continue;
                }
                loadQty.computeIfAbsent(resKey, k -> new HashMap<>()).merge(d, perDay, BigDecimal::add);
                loadMos.computeIfAbsent(resKey, k -> new HashMap<>()).computeIfAbsent(d, k -> new ArrayList<>()).add(mo.getMoNo());
            }

            rawRows.add(new ScheduleOrderRow(mo.getId(), mo.getMoNo(), mo.getMoType(), mo.getMoType().getLabel(),
                    mo.getStatus(), mo.getStatus().getLabel(), mo.getFactoryId(), f == null ? "-" : f.getName(),
                    mo.getWorkAreaId(), wa == null ? null : wa.getName(), mo.getFgItemId(),
                    fg == null ? "-" : fg.getCode(), fg == null ? "-" : fg.getName(),
                    mo.getPlannedQty(), rem, start, end, span, mo.getPriority(), mo.isScheduleLocked(),
                    cap, false, false));
        }

        // 汇总资源日负荷并回标工单是否超载 / 冲突
        java.util.Set<String> overloadedMoNos = new java.util.HashSet<>();
        java.util.Set<String> conflictMoNos = new java.util.HashSet<>();
        int totalOverloadedDays = 0;
        int totalConflictDays = 0;
        List<ResourceLoadRow> resources = new ArrayList<>();
        for (Map.Entry<String, String> e : nameMap.entrySet()) {
            String key = e.getKey();
            boolean isArea = key.startsWith("WORK_AREA:");
            Long resId = Long.parseLong(key.substring(key.indexOf(':') + 1));
            BigDecimal cap = capMap.get(key);
            BigDecimal co = changeoverMap.getOrDefault(key, BigDecimal.ZERO);
            List<ResourceDayLoad> dayLoads = new ArrayList<>();
            int overDays = 0;
            int confDays = 0;
            for (int i = 0; i < days; i++) {
                LocalDate d = from.plusDays(i);
                BigDecimal q = loadQty.getOrDefault(key, Map.of()).getOrDefault(d, BigDecimal.ZERO);
                List<String> mos = loadMos.getOrDefault(key, Map.of()).getOrDefault(d, List.of());
                BigDecimal pct = cap != null && cap.signum() > 0
                        ? q.multiply(new BigDecimal("100")).divide(cap, 1, RoundingMode.HALF_UP) : null;
                boolean over = cap != null && cap.signum() > 0 && q.compareTo(cap) > 0;
                boolean conf = isArea && mos.size() > 1;
                if (over) {
                    overDays++;
                    overloadedMoNos.addAll(mos);
                }
                if (conf) {
                    confDays++;
                    conflictMoNos.addAll(mos);
                }
                dayLoads.add(new ResourceDayLoad(d, q, cap, pct, over, conf, mos));
            }
            totalOverloadedDays += overDays;
            totalConflictDays += confDays;
            resources.add(new ResourceLoadRow(isArea ? "WORK_AREA" : "FACTORY", resId, e.getValue(),
                    cap, co, moCountMap.getOrDefault(key, 0), overDays, confDays, dayLoads));
        }

        List<ScheduleOrderRow> orders = rawRows.stream().map(r -> new ScheduleOrderRow(
                r.moId(), r.moNo(), r.moType(), r.moTypeLabel(), r.status(), r.statusLabel(),
                r.factoryId(), r.factoryName(), r.workAreaId(), r.workAreaName(),
                r.fgItemId(), r.fgCode(), r.fgName(), r.plannedQty(), r.remainingQty(),
                r.plannedStartDate(), r.plannedDate(), r.durationDays(), r.priority(), r.scheduleLocked(),
                r.resourceDailyCapacity(), overloadedMoNos.contains(r.moNo()), conflictMoNos.contains(r.moNo())
        )).toList();

        int ownCount = (int) orders.stream().filter(o -> o.moType() == MoType.OWN).count();
        int oemCount = orders.size() - ownCount;
        int unassigned = (int) orders.stream().filter(o -> o.moType() == MoType.OWN && o.workAreaId() == null).count();
        int locked = (int) orders.stream().filter(ScheduleOrderRow::scheduleLocked).count();
        return new ApsBoard(from, to, new BoardSummary(orders.size(), ownCount, oemCount, unassigned,
                totalOverloadedDays, totalConflictDays, locked), orders, resources);
    }

    @Transactional
    @LocksFirst
    public ScheduleOrderRow updateSchedule(Long moId, ScheduleReq req) {
        MfgOrder mo = mfgOrders.lockById(moId).orElseThrow(() -> BizException.notFound("生产单"));
        if (mo.getStatus() != MoStatus.PLANNED && mo.getStatus() != MoStatus.ISSUED) {
            throw new BizException("只有待发料或已发料的生产单才能调整排程");
        }
        if (req.plannedStartDate() != null && req.plannedStartDate().isAfter(req.plannedDate())) {
            throw new BizException("计划开工日期不能晚于计划完工日期");
        }
        WorkArea wa = null;
        if (req.workAreaId() != null) {
            wa = workAreas.findById(req.workAreaId()).orElseThrow(() -> BizException.notFound("生产区域"));
            if (!wa.isActive()) {
                throw new BizException("生产区域 " + wa.getName() + " 已停用");
            }
        }
        mo.setPlannedStartDate(req.plannedStartDate());
        mo.setPlannedDate(req.plannedDate());
        mo.setWorkAreaId(req.workAreaId());
        if (req.priority() != null) {
            mo.setPriority(req.priority());
        }
        if (req.scheduleLocked() != null) {
            mo.setScheduleLocked(req.scheduleLocked());
        }
        mfgOrders.save(mo);
        cache.evictPrefix("planning:");
        audit.log("调整APS排程", mo.getMoNo(),
                "开工=" + mo.getPlannedStartDate() + "，完工=" + mo.getPlannedDate()
                        + (wa == null ? "" : "，区域=" + wa.getName())
                        + "，优先级=" + mo.getPriority()
                        + (mo.isScheduleLocked() ? "（已冻结）" : ""));
        return board(30).orders().stream().filter(o -> o.moId().equals(moId)).findFirst()
                .orElseThrow(() -> BizException.notFound("生产单"));
    }

    /** 有限产能自动顺排：按优先级与原交期排序，跳过冻结单，遵守日产能与换产清场耗时。 */
    @Transactional
    public AutoScheduleResult autoSchedule(AutoScheduleReq req) {
        boolean apply = req != null && req.apply();
        LocalDate baseDate = req != null && req.startFrom() != null ? req.startFrom() : time.today();

        List<MfgOrder> planned = mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED)).stream()
                .filter(m -> m.getApprovalStatus() != PoApproval.REJECTED)
                .sorted(Comparator.comparingInt(MfgOrder::getPriority)
                        .thenComparing(MfgOrder::getPlannedDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(MfgOrder::getId))
                .toList();

        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, WorkArea> wam = workAreas.findAll().stream().collect(Collectors.toMap(WorkArea::getId, Function.identity()));
        var terms = supplyTerms.ofItems(planned.stream().map(MfgOrder::getFgItemId).distinct().toList());

        // 记录每个资源当前已被占到的最晚日期和上一单成品 ID（用于判断是否触发换产清场）
        Map<String, LocalDate> cursor = new HashMap<>();
        Map<String, Long> lastFgOnResource = new HashMap<>();

        // 先把已冻结单和已发料单的占用写入游标
        for (MfgOrder mo : mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED))) {
            if (mo.getApprovalStatus() == PoApproval.REJECTED) {
                continue;
            }
            if (mo.getStatus() == MoStatus.ISSUED || mo.isScheduleLocked()) {
                String resKey = resourceKey(mo, wam);
                LocalDate end = mo.getPlannedDate() == null ? baseDate : mo.getPlannedDate();
                cursor.merge(resKey, end.plusDays(1), (a, b) -> a.isAfter(b) ? a : b);
                lastFgOnResource.put(resKey, mo.getFgItemId());
            }
        }

        List<AutoScheduleMove> moves = new ArrayList<>();
        int changedCount = 0;
        for (MfgOrder mo : planned) {
            if (mo.isScheduleLocked()) {
                continue;
            }
            Partner f = pm.get(mo.getFactoryId());
            WorkArea wa = mo.getWorkAreaId() == null ? null : wam.get(mo.getWorkAreaId());
            Item fg = im.get(mo.getFgItemId());
            String resKey = resourceKey(mo, wam);
            String resName = wa != null && mo.getMoType() == MoType.OWN ? "产线 · " + wa.getName()
                    : (f == null ? "#" + mo.getFactoryId() : f.getName());
            BigDecimal cap = mo.getMoType() == MoType.OWN
                    ? (wa != null && wa.getDailyCapacity() != null ? wa.getDailyCapacity() : f == null ? null : f.getDailyCapacity())
                    : (f == null ? null : f.getDailyCapacity());
            Integer lead = terms.lead(mo.getFactoryId(), mo.getFgItemId());
            int dur = durationDays(mo.remainingQty(), cap, lead);

            LocalDate nextFree = cursor.getOrDefault(resKey, baseDate);
            if (nextFree.isBefore(baseDate)) {
                nextFree = baseDate;
            }
            boolean changeover = wa != null && wa.getChangeoverHours() != null && wa.getChangeoverHours().signum() > 0
                    && lastFgOnResource.containsKey(resKey) && !Objects.equals(lastFgOnResource.get(resKey), mo.getFgItemId());
            if (changeover) {
                nextFree = nextFree.plusDays(1);
            }
            LocalDate newStart = nextFree;
            LocalDate newEnd = newStart.plusDays(Math.max(0, dur - 1));
            cursor.put(resKey, newEnd.plusDays(1));
            lastFgOnResource.put(resKey, mo.getFgItemId());

            LocalDate oldStart = mo.getPlannedStartDate();
            LocalDate oldEnd = mo.getPlannedDate();
            boolean changed = !Objects.equals(oldStart, newStart) || !Objects.equals(oldEnd, newEnd);
            if (changed) {
                changedCount++;
                if (apply) {
                    mo.setPlannedStartDate(newStart);
                    mo.setPlannedDate(newEnd);
                    mfgOrders.save(mo);
                }
            }
            String note = (cap != null && cap.signum() > 0 ? "按日产能 " + cap.stripTrailingZeros().toPlainString() + " 需 " + dur + " 天" : "默认周期 " + dur + " 天")
                    + (changeover ? "（含换产清场 +1 天）" : "");
            moves.add(new AutoScheduleMove(mo.getId(), mo.getMoNo(), fg == null ? "-" : fg.getName(), resName,
                    mo.getPriority(), oldStart, oldEnd, newStart, newEnd, changed, note));
        }

        if (apply && changedCount > 0) {
            cache.evictPrefix("planning:");
            audit.log("执行APS有限产能重排", "共重排 " + changedCount + " 张工单",
                    moves.stream().filter(AutoScheduleMove::changed).map(m -> m.moNo() + "→" + m.newStart() + "~" + m.newEnd())
                            .collect(Collectors.joining("；")));
        }
        return new AutoScheduleResult(apply, moves.size(), changedCount, moves);
    }

    /** ATP / CTP 交期承诺试算：先核现有满足效期门槛的净可用库存，不足时看在制完工日，再不足按生产+备料+检验周期推算 CTP。 */
    @Transactional(readOnly = true)
    public AtpResult atp(Long fgItemId, @NotNull @Positive BigDecimal requestedQty, Integer minShelfPct) {
        Item fg = lookup.item(fgItemId);
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException("ATP / CTP 试算仅支持成品");
        }
        LocalDate today = time.today();
        double minRatio = minShelfPct == null || minShelfPct <= 0 ? 0.0 : minShelfPct / 100.0;

        Map<Long, Warehouse> wm = lookup.warehouseMap();
        List<Stock> rows = stocks.findByQtyGreaterThan(BigDecimal.ZERO).stream()
                .filter(s -> fgItemId.equals(s.getItemId()) && wm.get(s.getWarehouseId()).getKind() == WarehouseKind.OWN)
                .toList();
        Map<Long, Batch> bm = rows.isEmpty() ? Map.of()
                : batches.findAllById(rows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                        .collect(Collectors.toMap(Batch::getId, Function.identity()));
        BigDecimal sellable = BigDecimal.ZERO;
        for (Stock s : rows) {
            Batch b = bm.get(s.getBatchId());
            if (b == null || b.getStatus() != BatchStatus.RELEASED || ShelfLife.isExpired(b.getExpDate(), today)) {
                continue;
            }
            if (minRatio > 0) {
                Double r = ShelfLife.remainingRatio(b.getMfgDate(), b.getExpDate(), today);
                if (r != null && r < minRatio) {
                    continue;
                }
            }
            sellable = sellable.add(s.getQty());
        }

        // 扣减待审核经销商订货单占用
        BigDecimal firm = BigDecimal.ZERO;
        List<DealerOrder> openDealers = dealerOrders.findByStatus(DealerOrderStatus.SUBMITTED);
        if (!openDealers.isEmpty()) {
            for (DealerOrderLine dl : dealerOrderLines.findByOrderIdIn(openDealers.stream().map(DealerOrder::getId).toList())) {
                if (fgItemId.equals(dl.getItemId())) {
                    firm = firm.add(dl.getQty());
                }
            }
        }
        BigDecimal netAvail = sellable.subtract(firm).max(BigDecimal.ZERO);

        List<MfgOrder> wipMos = mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .filter(m -> fgItemId.equals(m.getFgItemId()) && !m.bulk() && m.getApprovalStatus() != PoApproval.REJECTED)
                .sorted(Comparator.comparing(MfgOrder::getPlannedDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        BigDecimal totalWip = wipMos.stream().map(MfgOrder::remainingQty).reduce(BigDecimal.ZERO, BigDecimal::add);

        if (netAvail.compareTo(requestedQty) >= 0) {
            return new AtpResult(fg.getId(), fg.getCode(), fg.getName(), fg.getUnit(), requestedQty, minShelfPct,
                    sellable, firm, netAvail, totalWip, BigDecimal.ZERO, true, today, "ATP_STOCK",
                    "现有净可用库存充足（满足" + (minShelfPct == null || minShelfPct == 0 ? "常规" : "≥" + minShelfPct + "% ") + "效期要求），当日即可发运");
        }

        // 依次叠加在制工单完工日期
        BigDecimal cum = netAvail;
        for (MfgOrder mo : wipMos) {
            cum = cum.add(mo.remainingQty());
            if (cum.compareTo(requestedQty) >= 0) {
                LocalDate promise = (mo.getPlannedDate() == null ? today : mo.getPlannedDate()).plusDays(Math.max(0, fg.getQcLeadDays()));
                if (promise.isBefore(today)) {
                    promise = today;
                }
                return new AtpResult(fg.getId(), fg.getCode(), fg.getName(), fg.getUnit(), requestedQty, minShelfPct,
                        sellable, firm, netAvail, totalWip, requestedQty.subtract(netAvail), false, promise, "ATP_WIP",
                        "在制工单 " + mo.getMoNo() + " 完工（" + mo.getPlannedDate() + "）"
                                + (fg.getQcLeadDays() > 0 ? "并经 " + fg.getQcLeadDays() + " 天放行检验" : "") + "后可满足交付");
            }
        }

        // 库存 + 在制仍不足：按 CTP（交付周期 + 产能排队）推算
        BigDecimal stillShort = requestedQty.subtract(cum);
        PlanningService.FgRow fgRow = planning.finishedGoods(new PlanningService.PlanParams(90, 30, 15, 60)).stream()
                .filter(r -> fgItemId.equals(r.itemId())).findFirst().orElse(null);
        int lead = fgRow == null ? 30 + Math.max(0, fg.getQcLeadDays()) : fgRow.leadDays();
        LocalDate ctpDate = today.plusDays(lead);
        return new AtpResult(fg.getId(), fg.getCode(), fg.getName(), fg.getUnit(), requestedQty, minShelfPct,
                sellable, firm, netAvail, totalWip, stillShort, false, ctpDate, "CTP_NEW_ORDER",
                "库存与在制合计缺口 " + stillShort.stripTrailingZeros().toPlainString() + " " + fg.getUnit()
                        + "，需新下生产/委托单，按综合交付周期 " + lead + " 天推算最早可承诺日期为 " + ctpDate);
    }

    private static String resourceKey(MfgOrder mo, Map<Long, WorkArea> wam) {
        if (mo.getMoType() == MoType.OWN && mo.getWorkAreaId() != null && wam.containsKey(mo.getWorkAreaId())) {
            return "WORK_AREA:" + mo.getWorkAreaId();
        }
        return "FACTORY:" + mo.getFactoryId();
    }

    private static int durationDays(BigDecimal qty, BigDecimal dailyCap, Integer leadDays) {
        if (dailyCap != null && dailyCap.signum() > 0 && qty != null && qty.signum() > 0) {
            return Math.max(1, qty.divide(dailyCap, 0, RoundingMode.CEILING).intValue());
        }
        if (leadDays != null && leadDays > 0) {
            return Math.min(30, leadDays);
        }
        return 1;
    }
}
