package com.cosmetic.scm.storage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.StockCheckResult;
import com.cosmetic.scm.domain.StockCheckScope;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.StockCheckRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

/**
 * 在库定期检查（《化妆品生产质量管理规范》第五十九条；检查要点委托生产版第 20 项第 3 点）：
 * 支持按仓库逐批检查在库成品（FG）、原包材与半成品（MATERIAL）或全部在库（ALL），
 * 异常的（疑似变质、破损、受污染）生成重大偏差挂到批次，超过使用期限的由系统判定、写明处理安排。
 */
@Service
@RequiredArgsConstructor
public class StockCheckService {

    static final int MAX_LINES = 2000;

    /** 数量是登记时的快照，所以检查日期不能太早。 */
    static final int MAX_BACKDATE_DAYS = 7;

    private final StockCheckRepository checks;
    private final StockCheckLineRepository lines;
    private final StockCheckFacts facts;
    private final DeviationRepository deviationRepo;
    private final DeviationService deviations;
    private final DocNoService docNo;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record LineReq(@NotNull(message = "请选择批次") Long batchId, boolean abnormal, @Size(max = 300, message = "说明最多 300 个字") String note) {
    }

    public record CreateReq(@NotNull(message = "请选择仓库") Long warehouseId, @NotNull(message = "请选择检查日期") LocalDate checkedOn,
                            @Size(max = 300, message = "备注最多 300 个字") String note,
                            @NotEmpty(message = "请逐批登记检查结果") @Size(max = MAX_LINES, message = "一次最多登记 2000 批") List<@Valid @NotNull(message = "请逐批登记检查结果") LineReq> lines,
                            StockCheckScope scope) {
        public CreateReq(Long warehouseId, LocalDate checkedOn, String note, List<LineReq> lines) {
            this(warehouseId, checkedOn, note, lines, StockCheckScope.FG);
        }
    }

    public record VoidReq(@NotBlank(message = "请写明作废原因") @Size(max = 300, message = "作废原因最多 300 个字") String reason) {
    }

    public record BatchRow(Long batchId, String batchNo, String itemCode, String itemName, String itemType, String unit,
                           BigDecimal qty, LocalDate expDate, String statusLabel) {
    }

    public record LineView(Long batchId, String batchNo, String itemCode, String itemName, String unit, BigDecimal qty, LocalDate expDate, StockCheckResult result,
                           String resultLabel, String note, String deviationNo, String deviationStatusLabel, boolean deviationOpen) {
    }

    /** lines 只在详情里给，列表里为空。 */
    public record CheckView(Long id, String checkNo, Long warehouseId, String warehouseName,
                            StockCheckScope scope, String scopeLabel,
                            LocalDate checkedOn, String note, int batchCount, int abnormal, int expired,
                            List<String> deviationNos, boolean voided, String voidReason, String voidedBy, LocalDateTime voidedAt, String createdBy, LocalDateTime createdAt,
                            List<LineView> lines) {
    }

    public record Overview(int intervalMonths, List<StockCheckFacts.WarehouseState> warehouses, List<CheckView> checks) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        return new Overview(facts.intervalMonths(), facts.states(time.today()), views(checks.findTop200ByOrderByCheckedOnDescIdDesc(), false));
    }

    @Transactional(readOnly = true)
    public List<BatchRow> batches(Long warehouseId) {
        return batches(warehouseId, StockCheckScope.FG);
    }

    @Transactional(readOnly = true)
    public List<BatchRow> batches(Long warehouseId, StockCheckScope scope) {
        StockCheckScope sc = scope == null ? StockCheckScope.FG : scope;
        requireWarehouse(warehouseId, sc);
        return facts.inStock(warehouseId, sc).stream().map(s -> new BatchRow(
                s.batch().getId(), s.batch().getBatchNo(), s.item().getCode(), s.item().getName(),
                s.item().getItemType().name(), s.item().getUnit(),
                s.qty(), s.batch().getExpDate(), s.batch().getStatus().getLabel())).toList();
    }

    @Transactional(readOnly = true)
    public CheckView detail(Long id) {
        return views(List.of(checks.findById(id).orElseThrow(() -> BizException.notFound("在库检查"))), true).get(0);
    }

    @Transactional(readOnly = true)
    public List<CheckView> exportRows(LocalDate from, LocalDate to) {
        return views(checks.findByCheckedOnBetweenOrderByCheckedOnAscIdAsc(from, to), true);
    }

    /** 登记一个仓库的一次检查，要包含这个仓库现在在库该范围的全部批次。 */
    @LocksFirst
    @Transactional
    public CheckView create(CreateReq req) {
        String no = docNo.next("ZJ", time.today());
        LocalDate on = req.checkedOn();
        LocalDate today = time.today();
        if (on.isAfter(today)) {
            throw new BizException("检查日期不能晚于今天");
        }
        if (on.isBefore(today.minusDays(MAX_BACKDATE_DAYS))) {
            throw new BizException("只能补登最近 " + MAX_BACKDATE_DAYS + " 天的检查：批次和数量按现在的在库情况记录，隔太久对不上");
        }
        StockCheckScope sc = req.scope() == null ? StockCheckScope.FG : req.scope();
        Warehouse w = requireWarehouse(req.warehouseId(), sc);
        String dup = sc == StockCheckScope.FG ? (w.getId() + "/" + on) : (w.getId() + "/" + on + "/" + sc.name());
        if (checks.existsByDupKey(dup)) {
            throw new BizException(w.getName() + " 在 " + on + " 已经登记过" + sc.getLabel() + "检查；录错的请先作废那条再重新登记");
        }
        Map<Long, LineReq> filled = new HashMap<>();
        for (LineReq l : req.lines()) {
            if (filled.put(l.batchId(), l) != null) {
                throw new BizException("同一批次只能填一行");
            }
        }
        List<StockCheckFacts.InStock> stock = facts.inStock(w.getId(), sc);
        List<String> missing = stock.stream().filter(s -> !filled.containsKey(s.batch().getId())).map(s -> s.batch().getBatchNo()).toList();
        long gone = filled.keySet().stream().filter(id -> stock.stream().noneMatch(s -> s.batch().getId().equals(id))).count();
        if (!missing.isEmpty() || gone > 0) {
            throw new BizException(w.getName() + " 的在库批次有变化" + (missing.isEmpty() ? "" : "，没有登记：" + String.join("、", missing.stream().limit(5).toList()))
                    + (gone > 0 ? "，有 " + gone + " 批已经不在这个仓库" : "") + "，请重新载入批次");
        }
        StockCheck c = new StockCheck();
        c.setCheckNo(no);
        c.setWarehouseId(w.getId());
        c.setScope(sc);
        c.setCheckedOn(on);
        c.setNote(blankToNull(req.note()));
        c.setDupKey(dup);
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        checks.save(c);
        List<StockCheckLine> saved = new ArrayList<>();
        for (StockCheckFacts.InStock s : stock.stream().sorted(Comparator.comparing((StockCheckFacts.InStock x) -> x.batch().getId())).toList()) {
            Batch b = s.batch();
            LineReq l = filled.get(b.getId());
            StockCheckLine line = new StockCheckLine();
            line.setCheckId(c.getId());
            line.setBatchId(b.getId());
            line.setQty(s.qty());
            line.setExpDate(b.getExpDate());
            line.setResult(StockCheckRule.judge(l.abnormal(), b.getExpDate(), on));
            line.setNote(blankToNull(l.note()));
            if (line.getResult() == StockCheckResult.ABNORMAL && line.getNote() == null) {
                throw new BizException(b.getBatchNo() + " 检查异常，请写明异常情况和处理安排（如变色、异味、破损，已隔离）");
            }
            if (line.getResult() == StockCheckResult.EXPIRED && line.getNote() == null) {
                throw new BizException(b.getBatchNo() + " 已于 " + b.getExpDate() + " 过期，请写明处理安排（如已隔离，申请报废）");
            }
            lines.save(line);
            saved.add(line);
        }
        Map<Long, StockCheckFacts.InStock> byBatch = stock.stream().collect(Collectors.toMap(s -> s.batch().getId(), Function.identity()));
        List<String> devNos = new ArrayList<>();
        for (StockCheckLine line : saved) {
            if (line.getResult() != StockCheckResult.ABNORMAL) {
                continue;
            }
            StockCheckFacts.InStock s = byBatch.get(line.getBatchId());
            Deviation d = openDeviationOf(line.getBatchId());
            if (d == null) {
                d = deviations.createForStockCheck(no, line.getBatchId(), on, "在库检查异常：" + s.batch().getBatchNo() + " " + s.item().getName(),
                        w.getName() + " 在库检查（" + sc.getLabel() + "）发现异常：批号 " + s.batch().getBatchNo() + "（" + s.item().getName() + "），在库 " + s.qty().stripTrailingZeros().toPlainString()
                                + " " + s.item().getUnit() + "。情况：" + line.getNote() + "。请评估是否冻结批次、报废或召回。");
            }
            line.setDeviationId(d.getId());
            lines.save(line);
            devNos.add(d.getDeviationNo());
        }
        long expired = saved.stream().filter(l -> l.getResult() == StockCheckResult.EXPIRED).count();
        audit.log("登记在库检查", no, w.getName() + "（" + sc.getLabel() + "），" + on + " 检查，" + saved.size() + " 批" + (expired > 0 ? "，过期 " + expired + " 批" : "")
                + (devNos.isEmpty() ? "" : "，异常 " + devNos.size() + " 批，偏差 " + String.join("、", devNos)), c.getNote());
        return detail(c.getId());
    }

    /** 这个批次以前在库检查挂的偏差还没关的，锁住后并入，否则返回 null。 */
    private Deviation openDeviationOf(Long batchId) {
        Long devId = lines.deviationIdsOf(batchId).stream().findFirst().orElse(null);
        if (devId == null) {
            return null;
        }
        return deviationRepo.lockById(devId).filter(d -> d.getStatus() == CaseStatus.OPEN).orElse(null);
    }

    @LocksFirst
    @Transactional
    public CheckView voidCheck(Long id, VoidReq req) {
        StockCheck c = checks.lockById(id).orElseThrow(() -> BizException.notFound("在库检查"));
        if (c.isVoided()) {
            throw new BizException("这条检查记录已经作废");
        }
        c.setVoided(true);
        c.setDupKey(null);
        c.setVoidReason(req.reason().trim());
        c.setVoidedBy(currentUser.usernameOrSystem());
        c.setVoidedAt(time.now());
        checks.save(c);
        CheckView v = detail(id);
        audit.log("作废在库检查", c.getCheckNo(), v.warehouseName() + "，" + c.getCheckedOn() + "，登记人 " + c.getCreatedBy()
                + (v.deviationNos().isEmpty() ? "" : "；偏差 " + String.join("、", v.deviationNos()) + " 不自动关闭，请质量部门评估"), c.getVoidReason());
        return v;
    }

    private Warehouse requireWarehouse(Long id, StockCheckScope scope) {
        Warehouse w = lookup.warehouse(id);
        if (scope == StockCheckScope.FG && w.getKind() == WarehouseKind.OEM) {
            throw new BizException(w.getName() + " 是受托厂寄存仓，存放物料，不做在库成品检查；如需检查寄存物料请选择“原包材/半成品”范围");
        }
        return w;
    }

    private List<CheckView> views(List<StockCheck> list, boolean withLines) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<StockCheckLine>> lm = lines.findByCheckIdInOrderById(list.stream().map(StockCheck::getId).toList()).stream()
                .collect(Collectors.groupingBy(StockCheckLine::getCheckId));
        Map<Long, Deviation> dm = deviationRepo.findAllById(lm.values().stream().flatMap(List::stream).map(StockCheckLine::getDeviationId).filter(Objects::nonNull)
                .distinct().toList()).stream().collect(Collectors.toMap(Deviation::getId, Function.identity()));
        Map<Long, Batch> bm = withLines ? facts.batchMap(lm.values().stream().flatMap(List::stream).map(StockCheckLine::getBatchId).collect(Collectors.toSet())) : Map.of();
        return list.stream().map(c -> {
            List<StockCheckLine> ls = lm.getOrDefault(c.getId(), List.of());
            StockCheckScope sc = c.getScope() == null ? StockCheckScope.FG : c.getScope();
            return new CheckView(c.getId(), c.getCheckNo(), c.getWarehouseId(), lookup.warehouse(c.getWarehouseId()).getName(),
                    sc, sc.getLabel(), c.getCheckedOn(), c.getNote(), ls.size(),
                    (int) ls.stream().filter(l -> l.getResult() == StockCheckResult.ABNORMAL).count(),
                    (int) ls.stream().filter(l -> l.getResult() == StockCheckResult.EXPIRED).count(),
                    ls.stream().filter(l -> l.getDeviationId() != null).map(l -> dm.get(l.getDeviationId()).getDeviationNo()).distinct().toList(),
                    c.isVoided(), c.getVoidReason(), c.getVoidedBy(), c.getVoidedAt(), c.getCreatedBy(), c.getCreatedAt(),
                    withLines ? ls.stream().map(l -> lineView(l, bm.get(l.getBatchId()), l.getDeviationId() == null ? null : dm.get(l.getDeviationId()))).toList() : null);
        }).toList();
    }

    private LineView lineView(StockCheckLine l, Batch b, Deviation d) {
        var i = lookup.item(b.getItemId());
        return new LineView(b.getId(), b.getBatchNo(), i.getCode(), i.getName(), i.getUnit(), l.getQty(), l.getExpDate(), l.getResult(), l.getResult().getLabel(), l.getNote(),
                d == null ? null : d.getDeviationNo(), d == null ? null : d.getStatus().getLabel(), d != null && d.getStatus() == CaseStatus.OPEN);
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
