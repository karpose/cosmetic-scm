package com.cosmetic.scm.inventory;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.oemqso.OemQsoRepository;
import com.cosmetic.scm.oemqso.OemQsoTerms;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.ConsignmentRule;
import com.cosmetic.scm.domain.rules.FefoAllocator;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.FormulaAccess;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 库存的唯一入口：建批次、增减库存、按 FEFO 分配。
 * 每次数量变化都锁住结存行并写一条流水；数量不允许为负。
 */
@Service
@RequiredArgsConstructor
public class InventoryService {
    private final com.cosmetic.scm.oemportal.OemReportRepository oemReports;
    private final OemQsoRepository oemQsos;
    private final com.cosmetic.scm.oemqso.OemQsoOfflineRepository oemQsoOfflines;

    @PersistenceContext
    private EntityManager entityManager;

    private final com.cosmetic.scm.production.MfgOrderRepository mfgOrders;
    private final com.cosmetic.scm.production.MfgIssueRepository mfgIssues;
    private final BatchRepository batches;
    private final StockRepository stocks;
    private final StockTxnRepository txns;
    private final com.cosmetic.scm.storage.StorageAreaRepository storageAreas;
    private final com.cosmetic.scm.audit.AuditService audit;
    private final MasterLookup lookup;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record BatchView(Long id, String batchNo, Long itemId, String itemCode, String itemName, String itemType,
                            String unit, LocalDate mfgDate, LocalDate expDate, Double shelfRatio,
                            BatchStatus status, String statusLabel, SourceType sourceType, String sourceNo,
                            Long partnerId, String partnerName, String extBatchNo, BigDecimal qtyIn,
                            BigDecimal onHand, boolean oemReleased, String freezeReason, LocalDateTime createdAt,
                            OemQsoTerms.Review qsoReview, String makerName) {
    }

    public record StockRow(Long stockId, Long batchId, String batchNo, Long itemId, String itemCode, String itemName,
                           String itemType, String unit, Long warehouseId, String warehouseName, BigDecimal qty,
                           BatchStatus status, String statusLabel, LocalDate mfgDate, LocalDate expDate,
                           Double shelfRatio, Long storageAreaId, String storageAreaName, String binCode) {
    }

    public record StockLocationReq(Long storageAreaId, @jakarta.validation.constraints.Size(max = 40) String binCode) {
    }

    public record RetainWarehouse(Long id, String name, BigDecimal qty) {
    }

    @Transactional(readOnly = true)
    public List<RetainWarehouse> retainWarehouses(Long batchId) {
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        return stocks.findByBatchId(batchId).stream()
                .filter(s -> s.getQty().signum() > 0 && wm.get(s.getWarehouseId()).getKind() != WarehouseKind.RETURN)
                .map(s -> new RetainWarehouse(s.getWarehouseId(), wm.get(s.getWarehouseId()).getName(), s.getQty()))
                .toList();
    }

    public record TxnView(Long id, String warehouseName, BigDecimal qtyDelta, String txnType, String refNo,
                          String operator, LocalDateTime createdAt) {
    }

    // ---------- 写操作（必须在业务事务内调用） ----------

    @Transactional(propagation = Propagation.MANDATORY)
    public Batch createBatch(String batchNo, Item item, LocalDate mfgDate, LocalDate expDate, BatchStatus status,
                             SourceType sourceType, String sourceNo, Long partnerId, String extBatchNo,
                             BigDecimal qtyIn) {
        Batch b = new Batch();
        b.setBatchNo(batchNo);
        b.setItemId(item.getId());
        b.setMfgDate(mfgDate);
        b.setExpDate(expDate);
        b.setStatus(status);
        b.setSourceType(sourceType);
        b.setSourceNo(sourceNo);
        b.setPartnerId(partnerId);
        b.setExtBatchNo(extBatchNo);
        b.setQtyIn(qtyIn);
        b.setCreatedAt(time.now());
        return batches.save(b);
    }

    /** 增减某批次在某仓库的数量。减少时不足会抛错，整个业务事务回滚。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Stock change(Batch batch, Long warehouseId, BigDecimal delta, TxnType type, String refNo) {
        if (delta == null || delta.signum() == 0) {
            throw new IllegalArgumentException("库存变动数量不能为 0");
        }
        Stock s = lockStock(batch.getId(), warehouseId).orElseGet(() -> {
            Stock n = new Stock();
            n.setBatchId(batch.getId());
            n.setItemId(batch.getItemId());
            n.setWarehouseId(warehouseId);
            n.setQty(BigDecimal.ZERO);
            return n;
        });
        BigDecimal after = s.getQty().add(delta);
        if (after.signum() < 0) {
            Warehouse w = lookup.warehouse(warehouseId);
            throw new BizException("库存不足：批次 " + batch.getBatchNo() + " 在 " + w.getName() + " 只有 "
                    + s.getQty().stripTrailingZeros().toPlainString());
        }
        s.setQty(after);
        stocks.save(s);

        StockTxn t = new StockTxn();
        t.setBatchId(batch.getId());
        t.setWarehouseId(warehouseId);
        t.setQtyDelta(delta);
        t.setTxnType(type);
        t.setRefNo(refNo);
        t.setOperator(currentUser.usernameOrSystem());
        t.setCreatedAt(time.now());
        txns.save(t);
        return s;
    }

    /**
     * 锁结存行并读到最新数量。同一事务里分配时可能已读过这一行：直接用锁查询，Hibernate 发现版本变了会报冲突，
     * 并发出库就会互相失败；所以先取 ID 再带锁刷新，排队后按实际库存判断够不够。
     */
    private java.util.Optional<Stock> lockStock(Long batchId, Long warehouseId) {
        return stocks.findIdByBatchAndWarehouse(batchId, warehouseId).map(id -> {
            entityManager.flush();
            Stock s = entityManager.find(Stock.class, id);
            entityManager.refresh(s, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            return s;
        });
    }

    /** 锁住结存行并返回最新数量，没有记录的返回 0。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal lockedQty(Long batchId, Long warehouseId) {
        return lockStock(batchId, warehouseId).map(Stock::getQty).orElse(BigDecimal.ZERO);
    }

    /**
     * 受托厂寄存仓里记在没完工委托单上的料，不能在库存作业或退供里动：单子上的净发料不会跟着变，完工时就核销不掉。
     * 这种料只能在生产单明细里“登记损耗”或“余料退库”。减库存之后调用：这时结存行已经锁住，发料、完工都排在后面。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireConsignmentKept(Batch b, Long warehouseId) {
        requireConsignmentKept(b, warehouseId, lockedQty(b.getId(), warehouseId));
    }

    /** remaining：减掉以后这个仓还剩多少。只做预先提示时用，真正扣减时用上面那个。 */
    public void requireConsignmentKept(Batch b, Long warehouseId, BigDecimal remaining) {
        List<com.cosmetic.scm.production.MfgIssueRepository.Held> held = mfgIssues.heldInConsignment(b.getId(), warehouseId);
        if (held.isEmpty()) {
            return;
        }
        BigDecimal kept = held.stream().map(com.cosmetic.scm.production.MfgIssueRepository.Held::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (remaining.compareTo(kept) < 0) {
            throw new BizException("批次 " + b.getBatchNo() + " 在 " + lookup.warehouse(warehouseId).getName() + " 有 " + kept.stripTrailingZeros().toPlainString()
                    + " 记在没完工的委托单 " + String.join("、", held.stream().map(com.cosmetic.scm.production.MfgIssueRepository.Held::getMoNo).toList())
                    + " 上，不能在这里减少。报废或丢失的，由质量部门在生产单明细里“登记损耗”；没用完的走“余料退库”");
        }
    }

    /**
     * 盘点：锁住结存行后按实盘数量调整，返回差异（实盘 - 账面）。差异为 0 时不写流水。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal adjustTo(Batch batch, Long warehouseId, BigDecimal counted, String refNo) {
        if (counted == null || counted.signum() < 0) {
            throw new BizException("实盘数量不能为负");
        }
        // 盘点表只列该仓有记录的批次。没有记录的不能按账面 0 算盘盈，否则错仓提交会凭空多出库存
        BigDecimal book = lockStock(batch.getId(), warehouseId).map(Stock::getQty).orElseThrow(() -> new BizException(
                "批次 " + batch.getBatchNo() + " 在该仓没有库存记录，不能盘点。请刷新盘点表后重新填写；货确实在这个仓时，先查清来源再走调拨"));
        BigDecimal delta = counted.subtract(book);
        if (delta.signum() != 0) {
            change(batch, warehouseId, delta, TxnType.ADJUST, refNo);
        }
        return delta;
    }

    /**
     * 扣减一组 FEFO 分配结果。执行时再次确认批次仍是“已放行”，防止分配后批次被冻结。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(List<FefoAllocator.Pick> picks, TxnType type, String refNo) {
        for (FefoAllocator.Pick p : picks) {
            change(lockReleased(p.batchId()), p.warehouseId(), p.qty().negate(), type, refNo);
        }
    }

    /** 锁住批次再判断状态：冻结和出库不会同时进行，冻结提交后这里一定能看到。用留厂余料发料时库存不动，也要这样核对。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Batch lockReleased(Long batchId) {
        return lockInStatus(batchId, BatchStatus.RELEASED);
    }

    /** 返工单领用的是判了不合格的成品，其他出库都要求已放行。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Batch lockInStatus(Long batchId, BatchStatus status) {
        Batch b = batch(batchId);
        entityManager.flush();
        entityManager.refresh(b, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        if (b.getStatus() != status) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前状态为" + b.getStatus().getLabel() + (status == BatchStatus.REJECTED ? "，不是不合格品，不能返工" : "，不能出库"));
        }
        return b;
    }

    // ---------- 分配（只读） ----------

    /**
     * 按 FEFO 为某物料分配已放行库存。
     *
     * @param warehouseIds 限定仓库，为空表示不限（退货隔离区始终排除）
     * @param minRatio     最低剩余效期比例，0~1
     */
    @Transactional(readOnly = true)
    public FefoAllocator.Result allocate(Long itemId, BigDecimal qty, Collection<Long> warehouseIds, double minRatio) {
        return allocateFrom(stocks.findByItemIdAndQtyGreaterThan(itemId, BigDecimal.ZERO), qty, warehouseIds, minRatio);
    }

    /**
     * 真正要扣库存时用：锁住这个物料的结存行再分配。并发出库同一物料时排队，
     * 后到的按前一单扣完后的最新库存分配，不会因为读到旧数据而误报“库存不足”。必须在写事务里调用。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public FefoAllocator.Result allocateForUpdate(Long itemId, BigDecimal qty, Collection<Long> warehouseIds, double minRatio) {
        return allocateFrom(stocks.lockByItemWithStock(itemId, BigDecimal.ZERO), qty, warehouseIds, minRatio);
    }

    /**
     * 受托厂寄存仓里的余料（没有记在没完工委托单上的）按先到期先出分配。只分配、不扣库存：料本来就在厂里，记到新单子上就占用了。
     * forUpdate 为真时先锁住这个物料的结存行再看占用，和同时发料的另一张单排队；预览传假。
     */
    @Transactional
    public FefoAllocator.Result allocateLeftover(Long itemId, BigDecimal qty, Long oemWarehouseId, boolean forUpdate) {
        List<Stock> rows = (forUpdate ? stocks.lockByItemWithStock(itemId, BigDecimal.ZERO) : stocks.findByItemIdAndQtyGreaterThan(itemId, BigDecimal.ZERO)).stream()
                .filter(s -> s.getWarehouseId().equals(oemWarehouseId)).toList();
        Map<Long, BigDecimal> free = new HashMap<>();
        for (Stock s : rows) {
            BigDecimal held = mfgIssues.heldInConsignment(s.getBatchId(), oemWarehouseId).stream()
                    .map(com.cosmetic.scm.production.MfgIssueRepository.Held::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
            free.put(s.getId(), ConsignmentRule.free(s.getQty(), held));
        }
        return allocateFrom(rows.stream().filter(s -> free.get(s.getId()).signum() > 0).toList(), qty, List.of(oemWarehouseId), 0, s -> free.get(s.getId()));
    }

    private FefoAllocator.Result allocateFrom(List<Stock> all, BigDecimal qty, Collection<Long> warehouseIds, double minRatio) {
        return allocateFrom(all, qty, warehouseIds, minRatio, Stock::getQty);
    }

    private FefoAllocator.Result allocateFrom(List<Stock> all, BigDecimal qty, Collection<Long> warehouseIds, double minRatio,
                                              Function<Stock, BigDecimal> available) {
        // 退货隔离区的货等待质量处置，任何情况下都不参与分配
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        List<Stock> rows = all.stream()
                .filter(s -> warehouseIds == null || warehouseIds.isEmpty() || warehouseIds.contains(s.getWarehouseId()))
                .filter(s -> wm.get(s.getWarehouseId()).getKind() != WarehouseKind.RETURN)
                .toList();
        Map<Long, Batch> bm = batches.findAllById(rows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        List<FefoAllocator.Candidate> candidates = new ArrayList<>();
        for (Stock s : rows) {
            Batch b = bm.get(s.getBatchId());
            if (b != null && b.getStatus() == BatchStatus.RELEASED) {
                candidates.add(new FefoAllocator.Candidate(b.getId(), b.getBatchNo(), s.getWarehouseId(), available.apply(s),
                        b.getMfgDate(), b.getExpDate()));
            }
        }
        return FefoAllocator.allocate(candidates, qty, minRatio, time.today());
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public Batch batch(Long id) {
        return batches.findById(id).orElseThrow(() -> BizException.notFound("批次"));
    }

    @Transactional(readOnly = true)
    public Batch batchByNo(String batchNo) {
        return batches.findByBatchNo(batchNo == null ? "" : batchNo.trim())
                .orElseThrow(() -> BizException.notFound("批号 " + batchNo + " "));
    }

    @Transactional(readOnly = true)
    public BigDecimal onHand(Long batchId) {
        return stocks.findByBatchId(batchId).stream().map(Stock::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional(readOnly = true)
    public List<Stock> stockOfBatch(Long batchId) {
        return stocks.findByBatchId(batchId);
    }

    @Transactional
    public StockRow updateStockLocation(Long stockId, StockLocationReq req) {
        Stock s = stocks.findById(stockId).orElseThrow(() -> BizException.notFound("库存记录"));
        Long areaId = req.storageAreaId();
        String areaName = null;
        if (areaId != null) {
            var area = storageAreas.findById(areaId).orElseThrow(() -> BizException.notFound("贮存区域"));
            if (!area.isActive()) {
                throw new BizException("贮存区域 " + area.getName() + " 已停用，不能指派库存");
            }
            if (area.getWarehouseId() != null && !area.getWarehouseId().equals(s.getWarehouseId())) {
                throw new BizException("贮存区域 " + area.getName() + " 不属于该库存所在仓库");
            }
            areaName = area.getName();
        }
        String bin = req.binCode() == null || req.binCode().isBlank() ? null : req.binCode().trim();
        s.setStorageAreaId(areaId);
        s.setBinCode(bin);
        stocks.save(s);
        Batch b = batch(s.getBatchId());
        Item i = lookup.item(s.getItemId());
        Warehouse w = lookup.warehouse(s.getWarehouseId());
        audit.log("指派货位", b.getBatchNo(), w.getName() + " → " + (areaName == null ? "未分区" : areaName)
                + (bin == null ? "" : " / 货位 " + bin));
        return new StockRow(s.getId(), b.getId(), b.getBatchNo(), i.getId(), i.getCode(), i.getName(),
                i.getItemType().name(), i.getUnit(), w.getId(), w.getName(), s.getQty(), b.getStatus(),
                b.getStatus().getLabel(), b.getMfgDate(), b.getExpDate(),
                ShelfLife.remainingRatio(b.getMfgDate(), b.getExpDate(), time.today()),
                s.getStorageAreaId(), areaName, s.getBinCode());
    }

    @Transactional(readOnly = true)
    public List<StockRow> listStock(ItemType type, Long warehouseId, String q, boolean includeZero) {
        List<Stock> rows;
        if (includeZero) {
            rows = stocks.findAll();
        } else if (warehouseId != null) {
            rows = stocks.findByWarehouseIdAndQtyGreaterThan(warehouseId, BigDecimal.ZERO);
        } else {
            rows = stocks.findByQtyGreaterThan(BigDecimal.ZERO);
        }
        Map<Long, Batch> bm = batches.findAllById(rows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, String> areaNames = storageAreas.findAllById(rows.stream().map(Stock::getStorageAreaId)
                .filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(com.cosmetic.scm.storage.StorageArea::getId, com.cosmetic.scm.storage.StorageArea::getName));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        LocalDate today = time.today();
        String needle = q == null ? "" : q.trim().toLowerCase();
        return rows.stream()
                .filter(s -> warehouseId == null || warehouseId.equals(s.getWarehouseId()))
                .map(s -> {
                    Batch b = bm.get(s.getBatchId());
                    Item i = im.get(s.getItemId());
                    Warehouse w = wm.get(s.getWarehouseId());
                    return new StockRow(s.getId(), b.getId(), b.getBatchNo(), i.getId(), i.getCode(), i.getName(),
                            i.getItemType().name(), i.getUnit(), w.getId(), w.getName(), s.getQty(), b.getStatus(),
                            b.getStatus().getLabel(), b.getMfgDate(), b.getExpDate(),
                            ShelfLife.remainingRatio(b.getMfgDate(), b.getExpDate(), today),
                            s.getStorageAreaId(), s.getStorageAreaId() == null ? null : areaNames.get(s.getStorageAreaId()), s.getBinCode());
                })
                .filter(r -> type == null || type.name().equals(r.itemType()))
                .filter(r -> needle.isEmpty() || (r.itemCode() + r.itemName() + r.batchNo()
                        + (r.binCode() == null ? "" : r.binCode())).toLowerCase().contains(needle))
                .sorted(Comparator.comparing(StockRow::itemType).thenComparing(StockRow::itemCode)
                        .thenComparing(StockRow::expDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(StockRow::batchNo))
                .toList();
    }

    /** 给登录的人看的库存明细。不能看配方的岗位，看不到受托厂寄存仓里的物料。 */
    @Transactional(readOnly = true)
    public List<StockRow> listVisibleStock(ItemType type, Long warehouseId, String q, boolean includeZero) {
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        return listStock(type, warehouseId, q, includeZero).stream()
                .filter(r -> !FormulaAccess.hidesStock(wm.get(r.warehouseId()).getKind(), ItemType.valueOf(r.itemType())))
                .toList();
    }

    /** 全部批次，导出用（页面列表只取最近 500 个）。 */
    @Transactional(readOnly = true)
    public List<BatchView> listAllBatches() {
        return toViews(batches.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<BatchView> listBatches(Collection<BatchStatus> statuses, String q) {
        List<Batch> list = statuses == null || statuses.isEmpty()
                ? batches.findTop500ByOrderByIdDesc()
                : batches.findByStatusInOrderByIdDesc(statuses);
        String needle = q == null ? "" : q.trim().toLowerCase();
        List<BatchView> views = toViews(list);
        if (needle.isEmpty()) {
            return views;
        }
        return views.stream()
                .filter(v -> (v.batchNo() + v.itemCode() + v.itemName()).toLowerCase().contains(needle))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<BatchView> toViews(List<Batch> list) {
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, BigDecimal> onHand = new HashMap<>();
        if (!list.isEmpty()) {
            for (Stock s : stocks.findByBatchIdIn(list.stream().map(Batch::getId).toList())) {
                onHand.merge(s.getBatchId(), s.getQty(), BigDecimal::add);
            }
        }
        LocalDate today = time.today();
        var reviews = OemQsoTerms.forBatches(list.stream().filter(b -> b.getStatus() == BatchStatus.PENDING_RELEASE).toList(),
                mfgOrders, oemReports, oemQsos, oemQsoOfflines);
        return list.stream().map(b -> toView(b, im, pm, onHand.getOrDefault(b.getId(), BigDecimal.ZERO), today, reviews.get(b.getId()))).toList();
    }

    public BatchView toView(Batch b, Map<Long, Item> im, Map<Long, Partner> pm, BigDecimal onHand, LocalDate today) {
        return toView(b, im, pm, onHand, today, null);
    }

    private BatchView toView(Batch b, Map<Long, Item> im, Map<Long, Partner> pm, BigDecimal onHand,
                             LocalDate today, OemQsoTerms.Review review) {
        Item i = im.get(b.getItemId());
        Partner p = b.getPartnerId() == null ? null : pm.get(b.getPartnerId());
        return new BatchView(b.getId(), b.getBatchNo(), i.getId(), i.getCode(), i.getName(), i.getItemType().name(),
                i.getUnit(), b.getMfgDate(), b.getExpDate(),
                ShelfLife.remainingRatio(b.getMfgDate(), b.getExpDate(), today), b.getStatus(),
                b.getStatus().getLabel(), b.getSourceType(), b.getSourceNo(), b.getPartnerId(),
                p == null ? null : p.getName(), b.getExtBatchNo(), b.getQtyIn(), onHand, b.isOemReleased(),
                b.getFreezeReason(), b.getCreatedAt(), review, b.getMakerName());
    }

    @Transactional(readOnly = true)
    public List<TxnView> txnsOfBatch(Long batchId) {
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        return txns.findByBatchIdOrderByIdDesc(batchId).stream()
                .map(t -> new TxnView(t.getId(), wm.get(t.getWarehouseId()).getName(),
                        // 发料数量除以生产数量就是每件用量
                        (t.getTxnType() == TxnType.ISSUE || t.getTxnType() == TxnType.ISSUE_BACK) && FormulaAccess.hidden() ? null : t.getQtyDelta(),
                        t.getTxnType().getLabel(), t.getRefNo(), t.getOperator(), t.getCreatedAt()))
                .toList();
    }
}
