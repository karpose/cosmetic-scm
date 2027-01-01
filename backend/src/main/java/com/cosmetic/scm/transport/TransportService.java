package com.cosmetic.scm.transport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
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
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.FieldDiff;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.EquipmentStatus;
import com.cosmetic.scm.domain.InvDocType;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.TransportDirection;
import com.cosmetic.scm.domain.TransportDocType;
import com.cosmetic.scm.domain.TransportMode;
import com.cosmetic.scm.domain.TransportStatus;
import com.cosmetic.scm.domain.rules.TransportRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InvDoc;
import com.cosmetic.scm.inventory.InvDocLine;
import com.cosmetic.scm.inventory.InvDocLineRepository;
import com.cosmetic.scm.inventory.InvDocRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.mes.Equipment;
import com.cosmetic.scm.mes.EquipmentRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.MoOutput;
import com.cosmetic.scm.production.MoOutputRepository;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.sales.SalesOrder;
import com.cosmetic.scm.sales.SalesOrderRepository;
import com.cosmetic.scm.sales.SoAllocation;
import com.cosmetic.scm.sales.SoAllocationRepository;
import com.cosmetic.scm.sales.SoLine;
import com.cosmetic.scm.sales.SoLineRepository;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

/**
 * 产品运输条件和运输记录（《化妆品生产质量管理规范》第五十九条；检查要点委托生产版序号 20 第 2 点）。
 * 支持销售发运（OUTBOUND）、受托厂成品到仓（INBOUND）和仓间调拨运输（TRANSFER）；
 * 支持“在途（IN_TRANSIT）→ 已签收（DELIVERED）”两阶段闭环以及温湿度监测设备台账校准校验。
 */
@Service
@RequiredArgsConstructor
public class TransportService {

    public static final int LIST_CAP = 500;

    /** 一条记录最多包含的单据数（一批快递揽收的电商订单）。 */
    public static final int MAX_DOCS = 500;

    /** 登记到仓/调拨运输时，可选最近多少天单据。 */
    public static final int INBOUND_LOOKBACK_DAYS = 120;

    private static final int FUTURE_TOLERANCE_MINUTES = 5;

    private static final DateTimeFormatter MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final TransportReqRepository reqs;
    private final TransportRecordRepository records;
    private final TransportDocRepository docs;
    private final SalesOrderRepository salesOrders;
    private final SoLineRepository soLines;
    private final SoAllocationRepository allocations;
    private final MfgOrderRepository mfgOrders;
    private final MoOutputRepository moOutputs;
    private final InvDocRepository invDocs;
    private final InvDocLineRepository invDocLines;
    private final EquipmentRepository equipmentRepo;
    private final BatchRepository batches;
    private final DeviationRepository deviationRepo;
    private final DeviationService deviationService;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    @Value("${scm.transport.record-grace-days:3}")
    private int graceDays;

    @Value("${scm.transport.deviation-level:MINOR}")
    private DeviationLevel deviationLevel;

    // ---------- 请求和视图 ----------

    public record ReqReq(@NotNull(message = "请选择成品") Long itemId,
                         @DecimalMin(value = "-80", message = "温度下限不能低于 -80℃") @DecimalMax(value = "100", message = "温度下限不能高于 100℃")
                         @Digits(integer = 3, fraction = 1, message = "温度最多 1 位小数") BigDecimal tempMin,
                         @DecimalMin(value = "-80", message = "温度上限不能低于 -80℃") @DecimalMax(value = "100", message = "温度上限不能高于 100℃")
                         @Digits(integer = 3, fraction = 1, message = "温度最多 1 位小数") BigDecimal tempMax,
                         boolean monitorRequired,
                         @Size(max = 300, message = "运输注意事项最多 300 个字") String handlingNote,
                         @NotNull(message = "请选择从哪天起要求登记") LocalDate effectiveFrom,
                         Boolean active) {
    }

    public record ReqView(Long id, Long itemId, String itemCode, String itemName, BigDecimal tempMin, BigDecimal tempMax, boolean monitorRequired,
                          String handlingNote, String text, LocalDate effectiveFrom, boolean active, String createdBy, LocalDateTime createdAt,
                          String updatedBy, LocalDateTime updatedAt) {
    }

    public record CreateReq(@NotNull(message = "请选择运输方向") TransportDirection direction,
                            @NotEmpty(message = "请至少选一张单据") @Size(max = MAX_DOCS, message = "一条运输记录最多 500 张单据，请分开登记") List<Long> docIds,
                            @NotNull(message = "请选择运输方式") TransportMode mode,
                            @Size(max = 100, message = "承运单位最多 100 个字") String carrier,
                            @Size(max = 100, message = "运单号最多 100 个字") String waybillNo,
                            @NotNull(message = "请选择发运时间") LocalDateTime shippedAt,
                            LocalDateTime deliveredAt,
                            boolean tempMonitored,
                            @DecimalMin(value = "-80", message = "温度不能低于 -80℃") @DecimalMax(value = "100", message = "温度不能高于 100℃")
                            @Digits(integer = 3, fraction = 1, message = "温度最多 1 位小数") BigDecimal tempLow,
                            @DecimalMin(value = "-80", message = "温度不能低于 -80℃") @DecimalMax(value = "100", message = "温度不能高于 100℃")
                            @Digits(integer = 3, fraction = 1, message = "温度最多 1 位小数") BigDecimal tempHigh,
                            @Size(max = 60, message = "记录仪编号最多 60 个字") String device,
                            boolean damaged,
                            @Size(max = 300, message = "异常情况最多 300 个字") String damageNote,
                            @Size(max = 300, message = "备注最多 300 个字") String note,
                            Long equipmentId,
                            Boolean inTransit) {
        public CreateReq(TransportDirection direction, List<Long> docIds, TransportMode mode, String carrier, String waybillNo,
                         LocalDateTime shippedAt, LocalDateTime deliveredAt, boolean tempMonitored, BigDecimal tempLow, BigDecimal tempHigh,
                         String device, boolean damaged, String damageNote, String note) {
            this(direction, docIds, mode, carrier, waybillNo, shippedAt, deliveredAt, tempMonitored, tempLow, tempHigh,
                    device, damaged, damageNote, note, null, false);
        }
    }

    /** 在途运输到达签收请求。 */
    public record DeliverReq(@NotNull(message = "请选择到达签收时间") LocalDateTime deliveredAt,
                             boolean tempMonitored,
                             @DecimalMin(value = "-80", message = "温度不能低于 -80℃") @DecimalMax(value = "100", message = "温度不能高于 100℃")
                             @Digits(integer = 3, fraction = 1, message = "温度最多 1 位小数") BigDecimal tempLow,
                             @DecimalMin(value = "-80", message = "温度不能低于 -80℃") @DecimalMax(value = "100", message = "温度不能高于 100℃")
                             @Digits(integer = 3, fraction = 1, message = "温度最多 1 位小数") BigDecimal tempHigh,
                             @Size(max = 60, message = "记录仪编号最多 60 个字") String device,
                             Long equipmentId,
                             boolean damaged,
                             @Size(max = 300, message = "异常情况最多 300 个字") String damageNote,
                             @Size(max = 300, message = "备注最多 300 个字") String note) {
    }

    public record VoidReq(@jakarta.validation.constraints.NotBlank(message = "请写明作废原因") @Size(max = 300, message = "作废原因最多 300 个字") String reason) {
    }

    public record Option(String code, String label) {
    }

    public record Candidate(TransportDocType docType, Long docId, String docNo, LocalDate date, String partyName, String warehouseName, String itemsText,
                            String batchesText, boolean required, String reqText) {
    }

    public record DocView(TransportDocType docType, String docTypeLabel, Long docId, String docNo, LocalDate date, String partyName, String warehouseName,
                          String itemsText, String batchesText) {
    }

    public record RecordView(Long id, String recordNo, TransportDirection direction, String directionLabel,
                             TransportStatus status, String statusLabel,
                             TransportMode mode, String modeLabel,
                             String carrier, String waybillNo, LocalDateTime shippedAt, LocalDateTime deliveredAt, String deliveredBy,
                             String reqText, boolean reqMonitor,
                             boolean tempMonitored, BigDecimal tempLow, BigDecimal tempHigh, String readingText,
                             String device, Long equipmentId, String equipmentCode,
                             boolean damaged, String damageNote, boolean conforming, String problem,
                             Long deviationId, String deviationNo, CaseStatus deviationStatus, String deviationStatusLabel,
                             String note, boolean voided, String voidReason, String voidedBy, LocalDateTime voidedAt,
                             String createdBy, LocalDateTime createdAt, List<DocView> docs, String docsText) {
    }

    public record RecordList(List<RecordView> rows, long total, int cap, LocalDate from, LocalDate to) {
    }

    public record MissingRow(TransportDirection direction, String directionLabel, LocalDate date, Long warehouseId, String place, long count,
                             Long docId, String docNo, boolean overdue, String detail) {
    }

    public record Missing(List<MissingRow> rows, int graceDays, long activeReqs) {
    }

    public record TodoRow(String kind, String title, String ref, String detail) {
    }

    public record CarrierStat(String carrier, long totalCount, long deliveredCount, long inTransitCount,
                              long conformingCount, long nonConformingCount, long damagedCount, double passRatePct) {
    }

    // ---------- 选项 ----------

    public List<Option> modes() {
        return java.util.Arrays.stream(TransportMode.values()).map(m -> new Option(m.name(), m.getLabel())).toList();
    }

    // ---------- 运输条件 ----------

    @Transactional(readOnly = true)
    public List<ReqView> requirements() {
        Map<Long, Item> items = lookup.itemMap();
        return reqs.findAllByOrderByIdAsc().stream().map(q -> reqView(q, items.get(q.getItemId())))
                .sorted(Comparator.comparing(ReqView::itemCode, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    }

    @Transactional
    public ReqView createRequirement(ReqReq req) {
        Item item = requireFg(req.itemId());
        if (reqs.existsByItemId(item.getId())) {
            throw new BizException(item.getName() + " 已经设了运输条件，请在列表里修改");
        }
        TransportReq q = new TransportReq();
        q.setItemId(item.getId());
        q.setActive(true);
        q.setCreatedBy(currentUser.usernameOrSystem());
        q.setCreatedAt(time.now());
        apply(q, req);
        reqs.saveAndFlush(q);
        audit.log("设定运输条件", item.getCode(), item.getName() + "：" + textOf(q) + "，" + q.getEffectiveFrom() + " 起出库和到仓要登记运输记录");
        return reqView(q, item);
    }

    @Transactional
    public ReqView updateRequirement(Long id, ReqReq req) {
        TransportReq q = reqs.lockById(id).orElseThrow(() -> BizException.notFound("运输条件"));
        if (!Objects.equals(q.getItemId(), req.itemId())) {
            throw new BizException("运输条件不能换成品；要给别的成品设条件请新增");
        }
        Item item = lookup.item(q.getItemId());
        Map<String, Object> before = fields(q);
        if (req.active() != null) {
            q.setActive(req.active());
        }
        apply(q, req);
        q.setUpdatedBy(currentUser.usernameOrSystem());
        q.setUpdatedAt(time.now());
        reqs.save(q);
        String diff = FieldDiff.of(before, fields(q));
        audit.log("修改运输条件", item == null ? String.valueOf(q.getItemId()) : item.getCode(), diff.isEmpty() ? "没有变化" : diff);
        return reqView(q, item);
    }

    private Item requireFg(Long itemId) {
        Item item = lookup.item(itemId);
        if (item == null) {
            throw BizException.notFound("物料");
        }
        if (item.getItemType() != ItemType.FG) {
            throw new BizException(item.getName() + " 不是成品；运输条件只给成品设");
        }
        return item;
    }

    private void apply(TransportReq q, ReqReq req) {
        String bad = TransportRule.checkRequirement(req.tempMin(), req.tempMax(), req.monitorRequired(), req.handlingNote());
        if (bad != null) {
            throw new BizException(bad);
        }
        q.setTempMin(req.tempMin());
        q.setTempMax(req.tempMax());
        q.setMonitorRequired(req.monitorRequired());
        q.setHandlingNote(blankToNull(req.handlingNote()));
        q.setEffectiveFrom(req.effectiveFrom());
    }

    private static String textOf(TransportReq q) {
        return TransportRule.text(q.getTempMin(), q.getTempMax(), q.isMonitorRequired(), q.getHandlingNote());
    }

    private Map<String, Object> fields(TransportReq q) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("温度下限", q.getTempMin());
        m.put("温度上限", q.getTempMax());
        m.put("记录途中温度", q.isMonitorRequired());
        m.put("注意事项", q.getHandlingNote());
        m.put("生效日期", q.getEffectiveFrom());
        m.put("启用", q.isActive());
        return m;
    }

    private static ReqView reqView(TransportReq q, Item item) {
        return new ReqView(q.getId(), q.getItemId(), item == null ? null : item.getCode(), item == null ? null : item.getName(), q.getTempMin(), q.getTempMax(),
                q.isMonitorRequired(), q.getHandlingNote(), textOf(q), q.getEffectiveFrom(), q.isActive(), q.getCreatedBy(), q.getCreatedAt(),
                q.getUpdatedBy(), q.getUpdatedAt());
    }

    // ---------- 登记时可选的单据 ----------

    @Transactional(readOnly = true)
    public List<Candidate> candidates(TransportDirection direction, LocalDate date, Long warehouseId) {
        if (direction == TransportDirection.OUTBOUND) {
            LocalDate d = date == null ? time.today() : date;
            List<SalesOrder> list = docs.unrecordedSos(d, warehouseId, TransportDocType.SO, PageRequest.of(0, MAX_DOCS));
            return soCandidates(list, names());
        }
        if (direction == TransportDirection.TRANSFER) {
            LocalDate day = date == null ? time.today() : date;
            LocalDate from = date == null ? day.minusDays(INBOUND_LOOKBACK_DAYS - 1L) : day;
            List<InvDoc> list = docs.unrecordedTransfers(from.atStartOfDay(), day.plusDays(1).atStartOfDay(),
                    warehouseId, TransportDocType.TRANSFER, PageRequest.of(0, MAX_DOCS));
            return transferCandidates(list, names());
        }
        LocalDate day = date == null ? time.today() : date;
        LocalDate from = date == null ? day.minusDays(INBOUND_LOOKBACK_DAYS - 1L) : day;
        return moCandidates(inbound(docs.unrecordedOemOutputs(from.atStartOfDay(), day.plusDays(1).atStartOfDay(), false, MoType.OEM, TransportDocType.MO)), names());
    }

    private List<Candidate> soCandidates(List<SalesOrder> list, Names n) {
        if (list.isEmpty()) {
            return List.of();
        }
        DocInfo info = soInfo(list, n);
        return list.stream().map(s -> {
            List<TransportRule.Requirement> r = info.reqs().getOrDefault(s.getId(), List.of());
            return new Candidate(TransportDocType.SO, s.getId(), s.getSoNo(), s.getOrderDate(), partyName(n, s.getCustomerId()), warehouseName(n, s.getWarehouseId()),
                    info.items().get(s.getId()), info.batches().get(s.getId()), !r.isEmpty(), r.isEmpty() ? null : TransportRule.combine(r).text());
        }).toList();
    }

    private List<Candidate> transferCandidates(List<InvDoc> list, Names n) {
        if (list.isEmpty()) {
            return List.of();
        }
        DocInfo info = transferInfo(list, n);
        return list.stream().map(d -> {
            List<TransportRule.Requirement> r = info.reqs().getOrDefault(d.getId(), List.of());
            String route = warehouseName(n, d.getFromWhId()) + " → " + warehouseName(n, d.getToWhId());
            return new Candidate(TransportDocType.TRANSFER, d.getId(), d.getDocNo(), d.getCreatedAt().toLocalDate(),
                    route, warehouseName(n, d.getFromWhId()),
                    info.items().get(d.getId()), info.batches().get(d.getId()), !r.isEmpty(), r.isEmpty() ? null : TransportRule.combine(r).text());
        }).toList();
    }

    private record Inbound(MoOutput out, MfgOrder mo) {
        Long id() { return out.getId(); }
        String no() { return out.getSeqNo() == 1 ? mo.getMoNo() : mo.getMoNo() + " 第 " + out.getSeqNo() + " 批"; }
        LocalDate date() { return out.getCreatedAt().toLocalDate(); }
    }

    private List<Inbound> inbound(List<MoOutput> list) {
        Map<Long, MfgOrder> mos = list.isEmpty() ? Map.of() : mfgOrders.findAllById(list.stream().map(MoOutput::getMoId).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        return list.stream().map(o -> new Inbound(o, mos.get(o.getMoId()))).toList();
    }

    private List<Candidate> moCandidates(List<Inbound> list, Names n) {
        if (list.isEmpty()) {
            return List.of();
        }
        DocInfo info = moInfo(list, n);
        return list.stream().map(m -> {
            List<TransportRule.Requirement> r = info.reqs().getOrDefault(m.id(), List.of());
            return new Candidate(TransportDocType.MO, m.id(), m.no(), m.date(), partyName(n, m.mo().getFactoryId()), null,
                    info.items().get(m.id()), info.batches().get(m.id()), !r.isEmpty(), r.isEmpty() ? null : TransportRule.combine(r).text());
        }).toList();
    }

    private record DocInfo(Map<Long, String> items, Map<Long, String> batches, Map<Long, List<TransportRule.Requirement>> reqs, Map<Long, Set<Long>> batchIds) {
    }

    private DocInfo soInfo(List<SalesOrder> list, Names n) {
        List<Long> ids = list.stream().map(SalesOrder::getId).toList();
        Map<Long, LocalDate> dates = list.stream().collect(Collectors.toMap(SalesOrder::getId, SalesOrder::getOrderDate));
        Map<Long, List<SoLine>> lines = soLines.findBySoIdIn(ids).stream().collect(Collectors.groupingBy(SoLine::getSoId));
        Map<Long, List<SoAllocation>> allocs = allocations.findBySoIdIn(ids).stream().collect(Collectors.groupingBy(SoAllocation::getSoId));
        Map<Long, Item> items = n.items();
        Set<Long> itemIds = lines.values().stream().flatMap(List::stream).map(SoLine::getItemId).collect(Collectors.toSet());
        Map<Long, TransportReq> active = activeReqs(itemIds);
        Map<Long, Batch> bs = batchMap(allocs.values().stream().flatMap(List::stream).map(SoAllocation::getBatchId).collect(Collectors.toSet()));
        Map<Long, String> itemText = new HashMap<>();
        Map<Long, String> batchText = new HashMap<>();
        Map<Long, List<TransportRule.Requirement>> r = new HashMap<>();
        Map<Long, Set<Long>> batchIds = new HashMap<>();
        for (Long id : ids) {
            List<SoLine> ls = lines.getOrDefault(id, List.of());
            itemText.put(id, ls.stream().map(l -> name(items, l.getItemId()) + " ×" + plain(l.getQty())).collect(Collectors.joining("、")));
            Set<Long> b = allocs.getOrDefault(id, List.of()).stream().map(SoAllocation::getBatchId).collect(Collectors.toCollection(LinkedHashSet::new));
            batchIds.put(id, b);
            batchText.put(id, b.stream().map(bs::get).filter(Objects::nonNull).map(Batch::getBatchNo).collect(Collectors.joining("、")));
            r.put(id, requirementsOf(ls.stream().map(SoLine::getItemId).distinct().toList(), active, items, dates.get(id)));
        }
        return new DocInfo(itemText, batchText, r, batchIds);
    }

    private DocInfo transferInfo(List<InvDoc> list, Names n) {
        List<Long> ids = list.stream().map(InvDoc::getId).toList();
        Map<Long, LocalDate> dates = list.stream().collect(Collectors.toMap(InvDoc::getId, d -> d.getCreatedAt().toLocalDate()));
        Map<Long, List<InvDocLine>> lines = invDocLines.findByDocIdIn(ids).stream().collect(Collectors.groupingBy(InvDocLine::getDocId));
        Map<Long, Item> items = n.items();
        Set<Long> itemIds = lines.values().stream().flatMap(List::stream).map(InvDocLine::getItemId).collect(Collectors.toSet());
        Map<Long, TransportReq> active = activeReqs(itemIds);
        Map<Long, Batch> bs = batchMap(lines.values().stream().flatMap(List::stream).map(InvDocLine::getBatchId).collect(Collectors.toSet()));
        Map<Long, String> itemText = new HashMap<>();
        Map<Long, String> batchText = new HashMap<>();
        Map<Long, List<TransportRule.Requirement>> r = new HashMap<>();
        Map<Long, Set<Long>> batchIds = new HashMap<>();
        for (Long id : ids) {
            List<InvDocLine> ls = lines.getOrDefault(id, List.of());
            itemText.put(id, ls.stream().map(l -> name(items, l.getItemId()) + " ×" + plain(l.getQty())).collect(Collectors.joining("、")));
            Set<Long> b = ls.stream().map(InvDocLine::getBatchId).collect(Collectors.toCollection(LinkedHashSet::new));
            batchIds.put(id, b);
            batchText.put(id, b.stream().map(bs::get).filter(Objects::nonNull).map(Batch::getBatchNo).collect(Collectors.joining("、")));
            r.put(id, requirementsOf(ls.stream().map(InvDocLine::getItemId).distinct().toList(), active, items, dates.get(id)));
        }
        return new DocInfo(itemText, batchText, r, batchIds);
    }

    private DocInfo moInfo(List<Inbound> list, Names n) {
        Map<Long, Item> items = n.items();
        Map<Long, TransportReq> active = activeReqs(list.stream().map(m -> m.mo().getFgItemId()).collect(Collectors.toSet()));
        Map<Long, Batch> bs = batchMap(list.stream().map(m -> m.out().getBatchId()).collect(Collectors.toSet()));
        Map<Long, String> itemText = new HashMap<>();
        Map<Long, String> batchText = new HashMap<>();
        Map<Long, List<TransportRule.Requirement>> r = new HashMap<>();
        Map<Long, Set<Long>> batchIds = new HashMap<>();
        for (Inbound m : list) {
            itemText.put(m.id(), name(items, m.mo().getFgItemId()) + " ×" + plain(m.out().getActualQty()));
            Batch b = bs.get(m.out().getBatchId());
            batchText.put(m.id(), b == null ? "" : b.getBatchNo());
            batchIds.put(m.id(), Set.of(m.out().getBatchId()));
            r.put(m.id(), requirementsOf(List.of(m.mo().getFgItemId()), active, items, m.date()));
        }
        return new DocInfo(itemText, batchText, r, batchIds);
    }

    private Map<Long, TransportReq> activeReqs(Collection<Long> itemIds) {
        return itemIds.isEmpty() ? Map.of()
                : reqs.findByItemIdInAndActiveTrue(itemIds).stream().collect(Collectors.toMap(TransportReq::getItemId, Function.identity()));
    }

    private static List<TransportRule.Requirement> requirementsOf(List<Long> itemIds, Map<Long, TransportReq> active, Map<Long, Item> items, LocalDate date) {
        List<TransportRule.Requirement> out = new ArrayList<>();
        for (Long id : itemIds) {
            TransportReq q = active.get(id);
            if (q != null && !q.getEffectiveFrom().isAfter(date)) {
                out.add(new TransportRule.Requirement(name(items, id), q.getTempMin(), q.getTempMax(), q.isMonitorRequired(), q.getHandlingNote()));
            }
        }
        return out;
    }

    private Map<Long, Batch> batchMap(Set<Long> ids) {
        return ids.isEmpty() ? Map.of() : batches.findAllById(ids).stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
    }

    /** 校验运输使用的监测设备台账状态与校准有效期。 */
    private String checkEquipment(Long equipmentId) {
        if (equipmentId == null) {
            return null;
        }
        Equipment eq = equipmentRepo.findById(equipmentId).orElseThrow(() -> BizException.notFound("温湿度记录设备"));
        if (eq.getStatus() != EquipmentStatus.IN_USE) {
            throw new BizException("监测设备 " + eq.getCode() + "（" + eq.getName() + "）当前状态为"
                    + eq.getStatus().getLabel() + "，不能用于运输温度记录");
        }
        if (eq.isNeedsCalibration() && eq.getNextDue() != null && eq.getNextDue().isBefore(time.today())) {
            throw new BizException("监测设备 " + eq.getCode() + "（" + eq.getName() + "）已过校准有效期（"
                    + eq.getNextDue() + "），请先完成校准");
        }
        return eq.getCode();
    }

    // ---------- 登记与在途签收 ----------

    @LocksFirst
    @Transactional
    public RecordView create(CreateReq req) {
        TransportDirection dir = req.direction();
        TransportDocType type = switch (dir) {
            case OUTBOUND -> TransportDocType.SO;
            case INBOUND -> TransportDocType.MO;
            case TRANSFER -> TransportDocType.TRANSFER;
        };
        List<Long> ids = req.docIds().stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw new BizException("请至少选一张单据");
        }
        List<SalesOrder> sos = new ArrayList<>();
        List<MoOutput> outs = new ArrayList<>();
        List<InvDoc> trs = new ArrayList<>();
        for (Long id : ids) {
            switch (dir) {
                case OUTBOUND -> sos.add(salesOrders.lockById(id).orElseThrow(() -> BizException.notFound("出库单")));
                case INBOUND -> outs.add(moOutputs.lockById(id).orElseThrow(() -> BizException.notFound("完工入库的批次")));
                case TRANSFER -> trs.add(invDocs.lockById(id).orElseThrow(() -> BizException.notFound("调拨单")));
            }
        }
        List<Inbound> mos = inbound(outs);
        Map<Long, String> docNos = new LinkedHashMap<>();
        sos.forEach(s -> docNos.put(s.getId(), s.getSoNo()));
        mos.forEach(m -> docNos.put(m.id(), m.no()));
        trs.forEach(t -> docNos.put(t.getId(), t.getDocNo()));
        if (dir == TransportDirection.INBOUND) {
            if (req.mode() == TransportMode.PICKUP) {
                throw new BizException("客户自提只用于销售发运；受托厂送货请选专车、物流、快递或冷链");
            }
            for (Inbound m : mos) {
                if (m.mo().getMoType() != MoType.OEM) {
                    throw new BizException(m.no() + " 是自产生产单；到仓运输只登记委托生产的成品");
                }
            }
        }
        if (dir == TransportDirection.TRANSFER) {
            if (req.mode() == TransportMode.PICKUP) {
                throw new BizException("仓间调拨不适用客户自提，请选专车、物流、快递或冷链");
            }
            for (InvDoc t : trs) {
                if (t.getDocType() != InvDocType.TRANSFER) {
                    throw new BizException(t.getDocNo() + " 不是仓间调拨单");
                }
            }
        }
        List<TransportDoc> taken = docs.findByDocTypeAndDocIdInAndDupKeyIsNotNull(type, ids);
        if (!taken.isEmpty()) {
            Map<Long, String> recNos = records.findAllById(taken.stream().map(TransportDoc::getRecordId).distinct().toList()).stream()
                    .collect(Collectors.toMap(TransportRecord::getId, TransportRecord::getRecordNo));
            throw new BizException(taken.stream().map(d -> docNos.get(d.getDocId()) + " 已在运输记录 " + recNos.get(d.getRecordId()) + " 里")
                    .collect(Collectors.joining("；")) + "。录错了请让质量部门作废那条记录后重新登记");
        }
        String carrier = blankToNull(req.carrier());
        if (carrier == null && req.mode() != TransportMode.PICKUP) {
            throw new BizException("请填写承运单位（客户自提可以不填）");
        }
        String eqCode = checkEquipment(req.equipmentId());
        boolean inTransit = Boolean.TRUE.equals(req.inTransit());
        LocalDateTime latest = time.now().plusMinutes(FUTURE_TOLERANCE_MINUTES);
        LocalDateTime shipped = req.shippedAt().truncatedTo(ChronoUnit.MINUTES);
        LocalDateTime delivered = inTransit ? null : (req.deliveredAt() == null ? null : req.deliveredAt().truncatedTo(ChronoUnit.MINUTES));
        if (shipped.isAfter(latest)) {
            throw new BizException("发运时间不能晚于现在");
        }
        if (delivered != null && (delivered.isBefore(shipped) || delivered.isAfter(latest))) {
            throw new BizException(delivered.isBefore(shipped) ? "到达时间不能早于发运时间" : "到达时间不能晚于现在");
        }
        for (SalesOrder s : sos) {
            if (shipped.toLocalDate().isBefore(s.getOrderDate())) {
                throw new BizException(s.getSoNo() + " 的出库日期是 " + s.getOrderDate() + "，发运时间不能早于出库日期");
            }
        }
        if (!inTransit) {
            String bad = TransportRule.checkReading(req.tempMonitored(), req.tempLow(), req.tempHigh());
            if (bad != null) {
                throw new BizException(bad);
            }
            if (!req.damaged() && blankToNull(req.damageNote()) != null) {
                throw new BizException("没有勾选“到货异常”时，请不要填写异常情况");
            }
            if (req.damaged() && blankToNull(req.damageNote()) == null) {
                throw new BizException("请写明到货异常的情况（破损、受潮、污染等）");
            }
        }

        Names n = names();
        DocInfo info = switch (dir) {
            case OUTBOUND -> soInfo(sos, n);
            case INBOUND -> moInfo(mos, n);
            case TRANSFER -> transferInfo(trs, n);
        };
        List<TransportRule.Requirement> all = new ArrayList<>();
        for (Long id : ids) {
            all.addAll(info.reqs().getOrDefault(id, List.of()));
        }
        TransportRule.Combined c = TransportRule.combine(all);
        boolean pickup = req.mode() == TransportMode.PICKUP;
        List<String> problems = inTransit ? List.of()
                : TransportRule.problems(c, pickup, req.tempMonitored(), req.tempLow(), req.tempHigh(), req.damaged(), req.damageNote());

        TransportRecord r = new TransportRecord();
        r.setRecordNo(docNo.next("YS", time.today()));
        r.setDirection(dir);
        r.setStatus(inTransit ? TransportStatus.IN_TRANSIT : TransportStatus.DELIVERED);
        r.setMode(req.mode());
        r.setCarrier(carrier);
        r.setWaybillNo(blankToNull(req.waybillNo()));
        r.setShippedAt(shipped);
        r.setDeliveredAt(delivered);
        r.setDeliveredBy(inTransit ? null : (delivered != null ? currentUser.usernameOrSystem() : null));
        r.setReqTempMin(c.tempMin());
        r.setReqTempMax(c.tempMax());
        r.setReqMonitor(c.monitor() && !pickup);
        r.setReqText(cut(c.text(), 600));
        r.setTempMonitored(!inTransit && req.tempMonitored());
        r.setTempLow(!inTransit && req.tempMonitored() ? req.tempLow() : null);
        r.setTempHigh(!inTransit && req.tempMonitored() ? req.tempHigh() : null);
        r.setEquipmentId(req.equipmentId());
        r.setDevice(blankToNull(req.device()) != null ? blankToNull(req.device()) : eqCode);
        r.setDamaged(!inTransit && req.damaged());
        r.setDamageNote(!inTransit && req.damaged() ? blankToNull(req.damageNote()) : null);
        r.setConforming(problems.isEmpty());
        r.setProblem(problems.isEmpty() ? null : cut(String.join("；", problems), 600));
        r.setNote(blankToNull(req.note()));
        r.setVoided(false);
        r.setCreatedBy(currentUser.usernameOrSystem());
        r.setCreatedAt(time.now());
        records.save(r);

        List<TransportDoc> links = new ArrayList<>();
        for (Long id : ids) {
            TransportDoc d = new TransportDoc();
            d.setRecordId(r.getId());
            d.setDocType(type);
            d.setDocId(id);
            d.setDupKey(TransportDoc.key(type, id));
            links.add(d);
        }
        docs.saveAll(links);

        String docsText = shortList(new ArrayList<>(docNos.values()), 5);
        Set<Long> batchIds = ids.stream().flatMap(id -> info.batchIds().getOrDefault(id, Set.of()).stream()).collect(Collectors.toCollection(LinkedHashSet::new));
        String batchText = ids.stream().map(id -> info.batches().get(id)).filter(t -> t != null && !t.isBlank()).distinct().collect(Collectors.joining("、"));
        String extra = "";
        if (!inTransit && !problems.isEmpty()) {
            Deviation dv = createTransportDeviation(r, c.text(), problems, docNos.values(), docsText, batchIds, batchText);
            r.setDeviationId(dv.getId());
            records.save(r);
            extra = "，不符合：" + String.join("；", problems) + "，生成偏差 " + dv.getDeviationNo();
        }
        audit.log(inTransit ? "登记发运（在途）" : "登记运输记录", r.getRecordNo(), dir.getLabel() + " " + docsText + "，" + req.mode().getLabel()
                + (carrier == null ? "" : " " + carrier) + "，" + fmt(shipped) + " 发运"
                + (inTransit ? "（在途待签收）" : "，条件 " + c.text() + "，途中温度 "
                + TransportRule.reading(req.tempMonitored(), req.tempLow(), req.tempHigh()) + (problems.isEmpty() ? "，符合" : extra)));
        return views(List.of(r)).get(0);
    }

    /** 在途运输到达签收：补录到达时间、途中温度、到货破损情况并执行合规判定与偏差立项。 */
    @LocksFirst
    @Transactional
    public RecordView deliver(Long id, DeliverReq req) {
        TransportRecord r = records.lockById(id).orElseThrow(() -> BizException.notFound("运输记录"));
        if (r.isVoided()) {
            throw new BizException("这条运输记录已作废，不能签收");
        }
        if (r.getStatus() != TransportStatus.IN_TRANSIT) {
            throw new BizException("运输记录 " + r.getRecordNo() + " 已签收完成，不能重复签收");
        }
        LocalDateTime latest = time.now().plusMinutes(FUTURE_TOLERANCE_MINUTES);
        LocalDateTime delivered = req.deliveredAt().truncatedTo(ChronoUnit.MINUTES);
        if (delivered.isBefore(r.getShippedAt())) {
            throw new BizException("到达签收时间不能早于发运时间 " + fmt(r.getShippedAt()));
        }
        if (delivered.isAfter(latest)) {
            throw new BizException("到达签收时间不能晚于现在");
        }
        String bad = TransportRule.checkReading(req.tempMonitored(), req.tempLow(), req.tempHigh());
        if (bad != null) {
            throw new BizException(bad);
        }
        if (!req.damaged() && blankToNull(req.damageNote()) != null) {
            throw new BizException("没有勾选“到货异常”时，请不要填写异常情况");
        }
        if (req.damaged() && blankToNull(req.damageNote()) == null) {
            throw new BizException("请写明到货异常的情况（破损、受潮、污染等）");
        }
        Long eqId = req.equipmentId() != null ? req.equipmentId() : r.getEquipmentId();
        String eqCode = checkEquipment(eqId);

        TransportRule.Combined combined = new TransportRule.Combined(
                r.getReqTempMin(), r.getReqTempMax(), r.isReqMonitor(),
                r.getReqText() == null ? "无特殊温控要求" : r.getReqText(), null);
        boolean pickup = r.getMode() == TransportMode.PICKUP;
        List<String> problems = TransportRule.problems(combined, pickup, req.tempMonitored(), req.tempLow(), req.tempHigh(), req.damaged(), req.damageNote());

        r.setStatus(TransportStatus.DELIVERED);
        r.setDeliveredAt(delivered);
        r.setDeliveredBy(currentUser.usernameOrSystem());
        r.setTempMonitored(req.tempMonitored());
        r.setTempLow(req.tempMonitored() ? req.tempLow() : null);
        r.setTempHigh(req.tempMonitored() ? req.tempHigh() : null);
        r.setEquipmentId(eqId);
        if (blankToNull(req.device()) != null) {
            r.setDevice(blankToNull(req.device()));
        } else if (r.getDevice() == null && eqCode != null) {
            r.setDevice(eqCode);
        }
        r.setDamaged(req.damaged());
        r.setDamageNote(req.damaged() ? blankToNull(req.damageNote()) : null);
        r.setConforming(problems.isEmpty());
        r.setProblem(problems.isEmpty() ? null : cut(String.join("；", problems), 600));
        if (blankToNull(req.note()) != null) {
            r.setNote(r.getNote() == null ? blankToNull(req.note()) : cut(r.getNote() + "；签收：" + blankToNull(req.note()), 300));
        }

        RecordView pre = views(List.of(r)).get(0);
        String extra = "";
        if (!problems.isEmpty()) {
            List<String> dnos = pre.docs().stream().map(DocView::docNo).toList();
            String docsText = shortList(dnos, 5);
            String batchText = pre.docs().stream().map(DocView::batchesText).filter(t -> t != null && !t.isBlank()).distinct().collect(Collectors.joining("、"));
            Deviation dv = createTransportDeviation(r, combined.text(), problems, dnos, docsText, Set.of(), batchText);
            r.setDeviationId(dv.getId());
            extra = "，不符合：" + String.join("；", problems) + "，生成偏差 " + dv.getDeviationNo();
        }
        records.save(r);
        audit.log("运输到货签收", r.getRecordNo(), r.getDirection().getLabel() + "，" + fmt(delivered) + " 签收，途中温度 "
                + TransportRule.reading(r.isTempMonitored(), r.getTempLow(), r.getTempHigh())
                + (problems.isEmpty() ? "，符合" : extra));
        return views(List.of(r)).get(0);
    }

    private Deviation createTransportDeviation(TransportRecord r, String reqText, List<String> problems,
                                               Collection<String> docNos, String docsText,
                                               Set<Long> batchIds, String batchText) {
        String title = cut("运输条件不符合：" + r.getDirection().getLabel() + " " + docsText, 200);
        String desc = cut(r.getRecordNo() + "，" + r.getMode().getLabel()
                + (r.getCarrier() == null ? "" : " " + r.getCarrier())
                + (r.getWaybillNo() == null ? "" : " 运单 " + r.getWaybillNo())
                + "，" + fmt(r.getShippedAt()) + " 发运" + (r.getDeliveredAt() == null ? "" : "、" + fmt(r.getDeliveredAt()) + " 到达")
                + "。运输条件：" + reqText + "；途中温度："
                + TransportRule.reading(r.isTempMonitored(), r.getTempLow(), r.getTempHigh())
                + "。不符合：" + String.join("；", problems)
                + "。单据：" + String.join("、", docNos) + (batchText.isEmpty() ? "" : "；批次：" + batchText)
                + "。请评估对产品质量的影响，必要时通知收货方并处置这些批次。", 1000);
        return deviationService.createForTransport(r.getRecordNo(), deviationLevel, r.getShippedAt().toLocalDate(),
                batchIds.size() == 1 ? batchIds.iterator().next() : null, title, desc);
    }

    // ---------- 承运商统计 ----------

    @Transactional(readOnly = true)
    public List<CarrierStat> carrierStats(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusDays(89) : from;
        List<TransportRecord> rows = records.findByShippedAtGreaterThanEqualAndShippedAtLessThanOrderByShippedAtAscIdAsc(
                f.atStartOfDay(), t.plusDays(1).atStartOfDay()).stream()
                .filter(r -> !r.isVoided()).toList();
        Map<String, List<TransportRecord>> byCarrier = rows.stream()
                .collect(Collectors.groupingBy(r -> r.getCarrier() == null || r.getCarrier().isBlank() ? "客户自提/未填" : r.getCarrier()));
        List<CarrierStat> out = new ArrayList<>();
        for (Map.Entry<String, List<TransportRecord>> e : byCarrier.entrySet()) {
            List<TransportRecord> list = e.getValue();
            long inTransit = list.stream().filter(r -> r.getStatus() == TransportStatus.IN_TRANSIT).count();
            long delivered = list.size() - inTransit;
            long conforming = list.stream().filter(r -> r.getStatus() != TransportStatus.IN_TRANSIT && r.isConforming()).count();
            long nonConforming = delivered - conforming;
            long damaged = list.stream().filter(TransportRecord::isDamaged).count();
            double rate = delivered == 0 ? 100.0 : Math.round(conforming * 1000.0 / delivered) / 10.0;
            out.add(new CarrierStat(e.getKey(), list.size(), delivered, inTransit, conforming, nonConforming, damaged, rate));
        }
        out.sort(Comparator.comparingLong(CarrierStat::totalCount).reversed().thenComparing(CarrierStat::carrier));
        return out;
    }

    // ---------- 作废 ----------

    @LocksFirst
    @Transactional
    public RecordView voidRecord(Long id, VoidReq req) {
        TransportRecord r = records.lockById(id).orElseThrow(() -> BizException.notFound("运输记录"));
        if (r.isVoided()) {
            throw new BizException("这条运输记录已经作废");
        }
        String reason = req.reason().trim();
        if (reason.isEmpty()) {
            throw new BizException("请写明作废原因");
        }
        List<TransportDoc> links = docs.lockByRecordId(r.getId());
        links.forEach(d -> d.setDupKey(null));
        docs.saveAll(links);
        r.setVoided(true);
        r.setVoidReason(reason);
        r.setVoidedBy(currentUser.usernameOrSystem());
        r.setVoidedAt(time.now());
        records.save(r);
        Deviation d = r.getDeviationId() == null ? null : deviationRepo.findById(r.getDeviationId()).orElse(null);
        audit.log("作废运输记录", r.getRecordNo(), r.getDirection().getLabel() + "，" + fmt(r.getShippedAt()) + " 发运，" + links.size() + " 张单据可以重新登记"
                + (d != null && d.getStatus() == CaseStatus.OPEN ? "；偏差 " + d.getDeviationNo() + " 请质量部门评估后关闭" : ""), reason);
        return views(List.of(r)).get(0);
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public RecordList list(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusDays(29) : from;
        if (f.isAfter(t)) {
            throw new BizException("开始日期不能晚于结束日期");
        }
        LocalDateTime start = f.atStartOfDay();
        LocalDateTime end = t.plusDays(1).atStartOfDay();
        List<TransportRecord> rows = records.findByShippedAtGreaterThanEqualAndShippedAtLessThanOrderByShippedAtDescIdDesc(start, end, PageRequest.of(0, LIST_CAP));
        return new RecordList(views(rows), records.countByShippedAtGreaterThanEqualAndShippedAtLessThan(start, end), LIST_CAP, f, t);
    }

    @Transactional(readOnly = true)
    public RecordView get(Long id) {
        return views(List.of(records.findById(id).orElseThrow(() -> BizException.notFound("运输记录")))).get(0);
    }

    @Transactional(readOnly = true)
    public List<RecordView> exportRows(LocalDate from, LocalDate to) {
        return views(records.findByShippedAtGreaterThanEqualAndShippedAtLessThanOrderByShippedAtAscIdAsc(from.atStartOfDay(), to.plusDays(1).atStartOfDay()));
    }

    @Transactional(readOnly = true)
    public Missing missing() {
        long active = reqs.countByActiveTrue();
        if (active == 0) {
            return new Missing(List.of(), graceDays, 0);
        }
        return new Missing(missingRows(names()), graceDays, active);
    }

    private List<MissingRow> missingRows(Names n) {
        List<TransportReq> active = reqs.findByActiveTrue();
        if (active.isEmpty()) {
            return List.of();
        }
        LocalDate today = time.today();
        LocalDate cutoff = today.minusDays(graceDays);
        LocalDate from = active.stream().map(TransportReq::getEffectiveFrom).min(Comparator.naturalOrder()).orElseThrow();
        List<MissingRow> out = new ArrayList<>();
        for (Object[] g : docs.missingSoGroups(from, today, TransportDocType.SO)) {
            Long wh = (Long) g[0];
            LocalDate d = (LocalDate) g[1];
            long cnt = ((Number) g[2]).longValue();
            boolean overdue = !d.isAfter(cutoff);
            out.add(new MissingRow(TransportDirection.OUTBOUND, TransportDirection.OUTBOUND.getLabel(), d, wh, warehouseName(n, wh), cnt, null, null, overdue,
                    d + " " + warehouseName(n, wh) + " 出库 " + cnt + " 张单据有设了运输条件的成品，还没有运输记录"
                            + (overdue ? "（超过 " + graceDays + " 天）" : "（出库后 " + graceDays + " 天内登记）")));
        }
        Map<Long, TransportReq> byItem = active.stream().collect(Collectors.toMap(TransportReq::getItemId, Function.identity()));
        Map<Long, Item> items = n.items();
        for (Inbound m : inbound(docs.unrecordedOemOutputs(from.atStartOfDay(), today.plusDays(1).atStartOfDay(), true, MoType.OEM, TransportDocType.MO))) {
            TransportReq q = byItem.get(m.mo().getFgItemId());
            LocalDate d = m.date();
            if (q == null || q.getEffectiveFrom().isAfter(d)) {
                continue;
            }
            boolean overdue = !d.isAfter(cutoff);
            String factory = partyName(n, m.mo().getFactoryId());
            out.add(new MissingRow(TransportDirection.INBOUND, TransportDirection.INBOUND.getLabel(), d, null, factory, 1, m.id(), m.no(),
                    overdue, d + " 完工入库的 " + name(items, m.mo().getFgItemId()) + "（" + factory + "）还没有到仓运输记录"
                    + (overdue ? "（超过 " + graceDays + " 天）" : "（完工后 " + graceDays + " 天内登记）")));
        }
        out.sort(Comparator.comparing(MissingRow::date).thenComparing(MissingRow::direction));
        return out;
    }

    @Transactional(readOnly = true)
    public List<TodoRow> todos() {
        List<TodoRow> out = new ArrayList<>();
        if (reqs.countByActiveTrue() > 0) {
            for (MissingRow m : missingRows(names())) {
                if (m.overdue()) {
                    out.add(new TodoRow("MISSING", m.direction() == TransportDirection.OUTBOUND ? "销售发运 " + m.place() : m.place(),
                            m.docNo() == null ? m.date().toString() : m.docNo(), m.detail()));
                }
            }
        }
        List<TransportRecord> bad = records.nonconformingWithDeviation(CaseStatus.OPEN);
        if (!bad.isEmpty()) {
            Map<Long, Deviation> ds = deviationRepo.findAllById(bad.stream().map(TransportRecord::getDeviationId).toList()).stream()
                    .collect(Collectors.toMap(Deviation::getId, Function.identity()));
            for (TransportRecord r : bad) {
                Deviation d = ds.get(r.getDeviationId());
                out.add(new TodoRow("NONCONFORM", r.getDirection().getLabel(), r.getRecordNo(), fmt(r.getShippedAt()) + " 发运，" + r.getProblem()
                        + (d == null ? "" : "，偏差 " + d.getDeviationNo() + " 还没关闭")));
            }
        }
        return out;
    }

    // ---------- 视图 ----------

    private List<RecordView> views(List<TransportRecord> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Names n = names();
        Map<Long, List<TransportDoc>> byRecord = docs.findByRecordIdIn(list.stream().map(TransportRecord::getId).toList()).stream()
                .collect(Collectors.groupingBy(TransportDoc::getRecordId));
        Set<Long> soIds = new LinkedHashSet<>();
        Set<Long> moIds = new LinkedHashSet<>();
        Set<Long> trIds = new LinkedHashSet<>();
        byRecord.values().forEach(ds -> ds.forEach(d -> {
            if (d.getDocType() == TransportDocType.SO) soIds.add(d.getDocId());
            else if (d.getDocType() == TransportDocType.MO) moIds.add(d.getDocId());
            else trIds.add(d.getDocId());
        }));
        Map<Long, DocView> soViews = new HashMap<>();
        if (!soIds.isEmpty()) {
            List<SalesOrder> sos = salesOrders.findAllById(soIds);
            DocInfo info = soInfo(sos, n);
            sos.forEach(s -> soViews.put(s.getId(), new DocView(TransportDocType.SO, TransportDocType.SO.getLabel(), s.getId(), s.getSoNo(), s.getOrderDate(),
                    partyName(n, s.getCustomerId()), warehouseName(n, s.getWarehouseId()), info.items().get(s.getId()), info.batches().get(s.getId()))));
        }
        Map<Long, DocView> moViews = new HashMap<>();
        if (!moIds.isEmpty()) {
            List<Inbound> mos = inbound(moOutputs.findAllById(moIds));
            DocInfo info = moInfo(mos, n);
            mos.forEach(m -> moViews.put(m.id(), new DocView(TransportDocType.MO, TransportDocType.MO.getLabel(), m.id(), m.no(), m.date(),
                    partyName(n, m.mo().getFactoryId()), null, info.items().get(m.id()), info.batches().get(m.id()))));
        }
        Map<Long, DocView> trViews = new HashMap<>();
        if (!trIds.isEmpty()) {
            List<InvDoc> trs = invDocs.findAllById(trIds);
            DocInfo info = transferInfo(trs, n);
            trs.forEach(t -> trViews.put(t.getId(), new DocView(TransportDocType.TRANSFER, TransportDocType.TRANSFER.getLabel(), t.getId(), t.getDocNo(),
                    t.getCreatedAt().toLocalDate(), warehouseName(n, t.getFromWhId()) + " → " + warehouseName(n, t.getToWhId()),
                    warehouseName(n, t.getFromWhId()), info.items().get(t.getId()), info.batches().get(t.getId()))));
        }
        Map<Long, Deviation> ds = deviationRepo.findAllById(list.stream().map(TransportRecord::getDeviationId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Deviation::getId, Function.identity()));
        List<Long> eqIds = list.stream().map(TransportRecord::getEquipmentId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> eqCodes = eqIds.isEmpty() ? Map.of()
                : equipmentRepo.findAllById(eqIds).stream().collect(Collectors.toMap(Equipment::getId, Equipment::getCode));
        return list.stream().map(r -> {
            List<DocView> dv = byRecord.getOrDefault(r.getId(), List.of()).stream()
                    .map(d -> switch (d.getDocType()) {
                        case SO -> soViews.get(d.getDocId());
                        case MO -> moViews.get(d.getDocId());
                        case TRANSFER -> trViews.get(d.getDocId());
                    }).filter(Objects::nonNull).toList();
            Deviation d = r.getDeviationId() == null ? null : ds.get(r.getDeviationId());
            TransportStatus st = r.getStatus() == null ? TransportStatus.DELIVERED : r.getStatus();
            return new RecordView(r.getId(), r.getRecordNo(), r.getDirection(), r.getDirection().getLabel(),
                    st, st.getLabel(),
                    r.getMode(), r.getMode().getLabel(), r.getCarrier(),
                    r.getWaybillNo(), r.getShippedAt(), r.getDeliveredAt(), r.getDeliveredBy(),
                    r.getReqText(), r.isReqMonitor(), r.isTempMonitored(), r.getTempLow(), r.getTempHigh(),
                    TransportRule.reading(r.isTempMonitored(), r.getTempLow(), r.getTempHigh()),
                    r.getDevice(), r.getEquipmentId(), r.getEquipmentId() == null ? null : eqCodes.get(r.getEquipmentId()),
                    r.isDamaged(), r.getDamageNote(), r.isConforming(),
                    r.getProblem(), r.getDeviationId(), d == null ? null : d.getDeviationNo(), d == null ? null : d.getStatus(),
                    d == null ? null : d.getStatus().getLabel(), r.getNote(), r.isVoided(), r.getVoidReason(), r.getVoidedBy(), r.getVoidedAt(), r.getCreatedBy(),
                    r.getCreatedAt(), dv, docsText(dv));
        }).toList();
    }

    private static String docsText(List<DocView> dv) {
        if (dv.isEmpty()) {
            return "";
        }
        DocView first = dv.get(0);
        String party = dv.stream().map(DocView::partyName).filter(Objects::nonNull).distinct().count() == 1 ? first.partyName() : null;
        return shortList(dv.stream().map(DocView::docNo).toList(), 3) + (party == null ? "，" + dv.stream().map(DocView::partyName).filter(Objects::nonNull).distinct().count() + " 家" : "，" + party);
    }

    // ---------- 工具 ----------

    private record Names(Map<Long, Partner> partners, Map<Long, Warehouse> warehouses, Map<Long, Item> items) {
    }

    private Names names() {
        return new Names(lookup.partnerMap(), lookup.warehouseMap(), lookup.itemMap());
    }

    private static String partyName(Names n, Long id) {
        Partner p = id == null ? null : n.partners().get(id);
        return p == null ? null : p.getName();
    }

    private static String warehouseName(Names n, Long id) {
        Warehouse w = id == null ? null : n.warehouses().get(id);
        return w == null ? null : w.getName();
    }

    private static String name(Map<Long, Item> items, Long id) {
        Item i = items.get(id);
        return i == null ? String.valueOf(id) : i.getName();
    }

    static String shortList(List<String> list, int max) {
        return list.size() <= max ? String.join("、", list) : String.join("、", list.subList(0, max)) + " 等 " + list.size() + " 张";
    }

    private static String plain(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }

    private static String fmt(LocalDateTime t) {
        return t == null ? "" : t.format(MIN);
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
