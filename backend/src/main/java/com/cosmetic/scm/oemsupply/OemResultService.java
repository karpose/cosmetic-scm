package com.cosmetic.scm.oemsupply;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.InspectionStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SpecAckMethod;
import com.cosmetic.scm.domain.rules.SpecLimit;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgIssueRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.quality.BatchInspection;
import com.cosmetic.scm.quality.BatchInspectionRepository;
import com.cosmetic.scm.quality.BatchInspectionResult;
import com.cosmetic.scm.quality.BatchInspectionResultRepository;
import com.cosmetic.scm.quality.QualityDecision;
import com.cosmetic.scm.quality.QualityDecisionRepository;
import com.cosmetic.scm.quality.QualitySpecLine;
import com.cosmetic.scm.quality.QualitySpecLineRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

/**
 * 委托方提供物料验收结果（《化妆品生产质量管理规范》第五十四条第二款；检查要点委托生产版第 12 项第 2 点“验收标准和验收结果”）。
 * 发给受托厂的每一批品牌供料，把检验放行结论、报告编号和现行有效的逐项检验结果提供给受托厂，受托厂逐批确认收到；
 * 不用门户的由质量部门登记线下交接。物料放行后检验记录不能再改，所以一家受托厂一批只确认一次。
 * 只提醒，不拦发料和放行。写操作先按 id 顺序锁批次（事务第一句），再核对归属和查重。
 */
@Service
@RequiredArgsConstructor
public class OemResultService {

    /** 完工多少天内还没确认的继续列出，和自查期间最长一年一致。 */
    static final int LOOKBACK_DAYS = 366;

    /** 一次最多确认多少批。 */
    static final int MAX_BATCHES = 200;

    private final MfgOrderRepository orders;
    private final MfgIssueRepository issues;
    private final BatchRepository batches;
    private final QualityDecisionRepository decisions;
    private final BatchInspectionRepository inspections;
    private final BatchInspectionResultRepository results;
    private final QualitySpecLineRepository specLines;
    private final OemResultAckRepository acks;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record OfflineReq(@NotNull(message = "请选择受托生产企业") Long factoryId,
                             @NotEmpty(message = "请选择批次") @Size(max = MAX_BATCHES, message = "一次最多登记 200 批") List<@NotNull(message = "请选择批次") Long> batchIds,
                             @NotBlank(message = "请填写受托厂的接收人") @Size(max = 64, message = "接收人最多 64 个字") String receiver,
                             @Size(max = 300, message = "备注最多 300 个字") String note) {
    }

    public record PortalReq(@NotEmpty(message = "请选择批次") @Size(max = MAX_BATCHES, message = "一次最多确认 200 批") List<@NotNull(message = "请选择批次") Long> batchIds) {
    }

    /** 一个检验项目的结果。source 是“自检”或“供方报告”。 */
    public record ResultLine(String name, String method, String limitText, String criteria, String result, boolean passed, String source) {
    }

    /**
     * 发给一家受托厂的一批品牌供料。reportNo、releasedOn 是检验放行的报告编号和日期；inspectedOn 为空表示没有录入逐项检验（只有放行结论）。
     * openOrder：用到它的委托单还有没完工的。
     */
    public record Row(Long factoryId, String factoryName, Long batchId, String batchNo, String extBatchNo, Long itemId, String itemCode, String itemName,
                      String itemTypeLabel, String unit, BigDecimal qty, LocalDate mfgDate, LocalDate expDate, String reportNo, LocalDate releasedOn, LocalDate inspectedOn,
                      List<ResultLine> results, List<String> moNos, boolean openOrder, boolean acked, String ackMethodLabel, String receiver, String ackNote,
                      LocalDateTime ackedAt) {

        Row withoutQty() {
            return new Row(factoryId, factoryName, batchId, batchNo, extBatchNo, itemId, itemCode, itemName, itemTypeLabel, unit, null, mfgDate, expDate, reportNo,
                    releasedOn, inspectedOn, results, moNos, openOrder, acked, ackMethodLabel, receiver, ackNote, ackedAt);
        }
    }

    public record AckView(LocalDateTime createdAt, String factoryName, String batchNo, String itemCode, String itemName, String reportNo, String methodLabel,
                          String receiver, String note, String createdBy) {
    }

    // ---------- 内部 ----------

    /** 没完工的委托单用到的全部批次，加上近一年完工、还没确认的。 */
    @Transactional(readOnly = true)
    public List<Row> list() {
        return visible(rows(recentOrders(null)));
    }

    /** 总览待办：没完工的委托单里还没确认验收结果的批次。 */
    @Transactional(readOnly = true)
    public List<Row> awaitingAck() {
        return rows(orders.findByMoTypeAndStatusIn(MoType.OEM, List.of(MoStatus.ISSUED))).stream().filter(r -> !r.acked()).toList();
    }

    /** 导出用：期间内的全部确认记录。 */
    @Transactional(readOnly = true)
    public List<AckView> ackRecords(LocalDate from, LocalDate to) {
        List<OemResultAck> list = acks.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        Map<Long, Batch> bm = batchMap(list.stream().map(OemResultAck::getBatchId).collect(Collectors.toSet()));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(a -> new AckView(a.getCreatedAt(), pm.get(a.getFactoryId()).getName(), bm.get(a.getBatchId()).getBatchNo(),
                im.get(a.getItemId()).getCode(), im.get(a.getItemId()).getName(), a.getReportNo(), a.getMethod().getLabel(), a.getReceiver(), a.getNote(),
                a.getCreatedBy())).toList();
    }

    /** 质量部门登记线下交接（受托厂不用门户时）。 */
    @LocksFirst
    @Transactional
    public List<Row> recordOffline(OfflineReq req) {
        List<Batch> locked = lock(req.batchIds());
        Partner f = lookup.partner(req.factoryId());
        if (f.getKind() != PartnerKind.OEM) {
            throw new BizException(f.getName() + " 不是受托生产企业");
        }
        Map<Long, Row> sent = sentTo(f.getId());
        List<String> repeated = locked.stream().filter(b -> sent.containsKey(b.getId()) && sent.get(b.getId()).acked()).map(Batch::getBatchNo).toList();
        if (!repeated.isEmpty()) {
            throw new BizException(f.getName() + " 已经确认过 " + String.join("、", repeated) + " 的验收结果，不用重复登记，请刷新");
        }
        for (Batch b : locked) {
            Row r = sent.get(b.getId());
            if (r == null) {
                throw new BizException(b.getBatchNo() + " 没有发给 " + f.getName() + "，或委托单完工超过一年，不能登记");
            }
            save(r, SpecAckMethod.OFFLINE, req.receiver().trim(), blankToNull(req.note()));
        }
        audit.log("登记物料验收结果线下交接", f.getName(), batchNos(locked) + "，接收人 " + req.receiver().trim(), blankToNull(req.note()));
        return list();
    }

    // ---------- 门户 ----------

    /** 本厂收到的品牌供料批次和验收结果。 */
    @Transactional(readOnly = true)
    public List<Row> mine() {
        return visible(rows(recentOrders(currentUser.portalPartnerId())));
    }

    /** 受托厂确认收到。不是发给本厂的批次一律当“不存在”；已确认过的跳过（重复点击不报错）。 */
    @LocksFirst
    @Transactional
    public List<Row> ack(PortalReq req) {
        List<Batch> locked = lock(req.batchIds());
        Long factoryId = currentUser.portalPartnerId();
        Map<Long, Row> sent = sentTo(factoryId);
        if (locked.stream().anyMatch(b -> !sent.containsKey(b.getId()))) {
            throw BizException.notFound("物料批次");
        }
        List<Batch> fresh = locked.stream().filter(b -> !sent.get(b.getId()).acked()).toList();
        if (!fresh.isEmpty()) {
            AppUser u = currentUser.get();
            String name = u.getDisplayName() == null || u.getDisplayName().isBlank() ? u.getUsername() : u.getDisplayName();
            String receiver = name.length() > 64 ? name.substring(0, 64) : name;
            fresh.forEach(b -> save(sent.get(b.getId()), SpecAckMethod.PORTAL, receiver, null));
            audit.log("受托厂确认物料验收结果", lookup.partner(factoryId).getName(), batchNos(fresh));
        }
        return mine();
    }

    // ---------- 组装 ----------

    private List<Batch> lock(List<Long> ids) {
        List<Batch> out = new ArrayList<>();
        for (Long id : ids.stream().distinct().sorted().toList()) {
            out.add(batches.lockById(id).orElseThrow(() -> BizException.notFound("物料批次")));
        }
        return out;
    }

    private static String batchNos(List<Batch> list) {
        String head = list.stream().limit(10).map(Batch::getBatchNo).collect(Collectors.joining("、"));
        return list.size() > 10 ? head + " 等 " + list.size() + " 批" : head;
    }

    /** 没完工的和近一年完工的委托单；factoryId 为空表示全部受托厂。 */
    private List<MfgOrder> recentOrders(Long factoryId) {
        LocalDateTime now = time.now();
        List<MfgOrder> list = new ArrayList<>(orders.findByMoTypeAndStatusIn(MoType.OEM, List.of(MoStatus.ISSUED)));
        list.addAll(orders.findByMoTypeAndCompletedAtGreaterThanEqualAndCompletedAtLessThan(MoType.OEM, now.minusDays(LOOKBACK_DAYS), now.plusDays(1)));
        return factoryId == null ? list : list.stream().filter(m -> factoryId.equals(m.getFactoryId())).toList();
    }

    private Map<Long, Row> sentTo(Long factoryId) {
        return rows(recentOrders(factoryId)).stream().collect(Collectors.toMap(Row::batchId, Function.identity()));
    }

    private static List<Row> visible(List<Row> rows) {
        return rows.stream().filter(r -> r.openOrder() || !r.acked()).toList();
    }

    private void save(Row r, SpecAckMethod method, String receiver, String note) {
        OemResultAck a = new OemResultAck();
        a.setFactoryId(r.factoryId());
        a.setBatchId(r.batchId());
        a.setItemId(r.itemId());
        a.setReportNo(r.reportNo());
        a.setMethod(method);
        a.setReceiver(receiver);
        a.setNote(note);
        a.setCreatedBy(currentUser.usernameOrSystem());
        a.setCreatedAt(time.now());
        acks.save(a);
    }

    private List<Row> rows(List<MfgOrder> mos) {
        List<SuppliedBatches.Sent> sent = SuppliedBatches.of(mos, issues);
        if (sent.isEmpty()) {
            return List.of();
        }
        Set<Long> batchIds = sent.stream().map(SuppliedBatches.Sent::batchId).collect(Collectors.toSet());
        Set<Long> factoryIds = sent.stream().map(SuppliedBatches.Sent::factoryId).collect(Collectors.toSet());
        Map<Long, Batch> bm = batchMap(batchIds);
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, QualityDecision> released = new HashMap<>();
        decisions.findByBatchIdIn(batchIds).stream().filter(d -> d.getDecision() == Decision.RELEASED)
                .forEach(d -> released.merge(d.getBatchId(), d, (a, b) -> a.getId() > b.getId() ? a : b));
        Map<Long, BatchInspection> inspected = new HashMap<>();
        inspections.findByBatchIdInAndStatus(batchIds, InspectionStatus.VALID)
                .forEach(i -> inspected.merge(i.getBatchId(), i, (a, b) -> a.getId() > b.getId() ? a : b));
        Map<Long, List<ResultLine>> lines = resultLines(inspected.values());
        Map<String, OemResultAck> acked = acks.findByFactoryIdInAndBatchIdIn(factoryIds, batchIds).stream()
                .collect(Collectors.toMap(a -> SuppliedBatches.key(a.getFactoryId(), a.getBatchId()), Function.identity()));
        List<Row> out = new ArrayList<>();
        for (SuppliedBatches.Sent s : sent) {
            Batch b = bm.get(s.batchId());
            Item i = im.get(s.itemId());
            QualityDecision d = released.get(s.batchId());
            BatchInspection ins = inspected.get(s.batchId());
            OemResultAck a = acked.get(SuppliedBatches.key(s.factoryId(), s.batchId()));
            out.add(new Row(s.factoryId(), pm.get(s.factoryId()).getName(), b.getId(), b.getBatchNo(), b.getExtBatchNo(), i.getId(), i.getCode(), i.getName(),
                    i.getItemType().getLabel(), i.getUnit(), s.qty(), b.getMfgDate(), b.getExpDate(), d == null ? null : d.getReportNo(), d == null ? null : d.getSignedAt().toLocalDate(),
                    ins == null ? null : ins.getInspectedDate(), ins == null ? List.of() : lines.getOrDefault(ins.getId(), List.of()),
                    s.orders().stream().map(MfgOrder::getMoNo).toList(), s.orders().stream().anyMatch(m -> m.getStatus() == MoStatus.ISSUED),
                    a != null, a == null ? null : a.getMethod().getLabel(), a == null ? null : a.getReceiver(), a == null ? null : a.getNote(),
                    a == null ? null : a.getCreatedAt()));
        }
        out.sort(Comparator.comparing(Row::acked).thenComparing(Row::factoryName).thenComparing(Row::itemCode).thenComparing(Row::batchNo));
        return out;
    }

    private Map<Long, List<ResultLine>> resultLines(Collection<BatchInspection> list) {
        if (list.isEmpty()) {
            return Map.of();
        }
        List<BatchInspectionResult> rs = results.findByInspectionIdIn(list.stream().map(BatchInspection::getId).toList());
        Map<Long, QualitySpecLine> sl = specLines.findAllById(rs.stream().map(BatchInspectionResult::getSpecLineId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(QualitySpecLine::getId, Function.identity()));
        Map<Long, List<ResultLine>> out = new LinkedHashMap<>();
        rs.stream().filter(r -> sl.containsKey(r.getSpecLineId())).sorted(Comparator.comparing(r -> sl.get(r.getSpecLineId()).getLineNo())).forEach(r -> {
            QualitySpecLine l = sl.get(r.getSpecLineId());
            String value = r.getValueNum() == null ? null
                    : r.getValueNum().stripTrailingZeros().toPlainString() + (l.getUnit() == null ? "" : " " + l.getUnit());
            String text = java.util.stream.Stream.of(value, r.getValueText()).filter(Objects::nonNull).filter(x -> !x.isBlank()).collect(Collectors.joining("，"));
            out.computeIfAbsent(r.getInspectionId(), k -> new ArrayList<>()).add(new ResultLine(l.getName(), l.getMethod(),
                    SpecLimit.text(l.getMinValue(), l.getMaxValue(), l.getUnit()), l.getCriteria(), text, r.isPassed(), r.getSource().getLabel()));
        });
        return out;
    }

    private Map<Long, Batch> batchMap(Collection<Long> ids) {
        return batches.findAllById(ids).stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
