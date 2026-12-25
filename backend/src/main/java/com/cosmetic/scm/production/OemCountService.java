package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.FactoryRecordMethod;
import com.cosmetic.scm.domain.InvDocType;
import com.cosmetic.scm.domain.MaterialCountStatus;
import com.cosmetic.scm.domain.MaterialResolution;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InvDoc;
import com.cosmetic.scm.inventory.InvDocLine;
import com.cosmetic.scm.inventory.InvDocLineRepository;
import com.cosmetic.scm.inventory.InvDocRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.inventory.StockTxn;
import com.cosmetic.scm.inventory.StockTxnRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 寄存物料对账：受托厂按批报实盘数量，和寄存仓账面比。相符的直接完成；有差异、或者有账上没有的料，由质量部门逐批处理。
 * 要包含寄存仓现有的全部原料和包材批次。登记时第一句取单号锁住流水行，再查重；不锁仓库行（库存流水的外键共享锁会和它死锁）。
 */
@Service
@RequiredArgsConstructor
public class OemCountService {

    /** 实盘最多可以补报几天前的。 */
    static final int MAX_BACKDATE_DAYS = 7;

    static final int MAX_LINES = 1000;

    private final OemMaterialCountRepository counts;
    private final OemMaterialCountLineRepository countLines;
    private final ConsignmentStock consignment;
    private final StockTxnRepository txns;
    private final InventoryService inventory;
    private final InvDocRepository docs;
    private final InvDocLineRepository docLines;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record LineReq(@NotNull(message = "请选择批次") Long batchId,
                          @NotNull(message = "请填写实盘数量") @PositiveOrZero(message = "实盘数量不能为负") @Qty BigDecimal countedQty,
                          @Size(max = 300, message = "说明最多 300 个字") String note) {
    }

    public record CountReq(@NotNull(message = "请选择寄存仓") Long warehouseId,
                           @NotNull(message = "请选择盘点日期") LocalDate countedOn,
                           @Size(max = 64, message = "盘点人最多 64 个字") String counter,
                           @Size(max = 300, message = "账上没有的料最多写 300 个字") String extraNote,
                           @NotNull(message = "请逐批填写实盘数量") @Size(max = MAX_LINES, message = "一次最多 1000 批") List<@Valid @NotNull LineReq> lines) {
    }

    public record ResolveLineReq(@NotNull(message = "请选择批次") Long lineId,
                                 @NotNull(message = "请选择处理方式") MaterialResolution resolution,
                                 @Size(max = 300, message = "说明最多 300 个字") String note) {
    }

    public record ResolveReq(@NotNull(message = "请逐批选择处理方式") List<@Valid @NotNull ResolveLineReq> lines,
                             @NotBlank(message = "请填写差异原因") @Size(max = 300, message = "差异原因最多 300 个字") String note,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    public record LineView(Long id, Long batchId, String batchNo, String itemCode, String itemName, String unit, BigDecimal bookQty, BigDecimal countedQty,
                           BigDecimal diff, String note, String resolutionLabel, String resolveNote) {
    }

    public record CountView(Long id, String countNo, Long factoryId, String factoryName, String warehouseName, LocalDate countedOn, String methodLabel,
                            String counter, String extraNote, int batchCount, int diffCount, MaterialCountStatus status, String statusLabel, String resolveNote,
                            String resolvedBy, LocalDateTime resolvedAt, String invDocNo, String createdBy, LocalDateTime createdAt, List<LineView> lines) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public List<CountView> recent() {
        return views(counts.findTop200ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<CountView> recentOf(Long factoryId) {
        return views(counts.findTop50ByFactoryIdOrderByIdDesc(factoryId));
    }

    @Transactional(readOnly = true)
    public List<CountView> between(LocalDate from, LocalDate to) {
        return views(counts.findByCountedOnBetweenOrderById(from, to));
    }

    @Transactional(readOnly = true)
    public List<CountView> pending() {
        return views(counts.findByStatusOrderById(MaterialCountStatus.PENDING));
    }

    // ---------- 写操作 ----------

    /** 受托厂在门户提交。不是本厂的寄存仓当“不存在”。 */
    @Transactional
    @LocksFirst
    public void submitInPortal(CountReq req) {
        String no = docNo.next("DZ", time.today());
        Long factoryId = currentUser.portalPartnerId();
        Warehouse w = warehouse(req.warehouseId()).filter(x -> factoryId.equals(x.getPartnerId())).orElseThrow(() -> BizException.notFound("寄存仓"));
        AppUser u = currentUser.get();
        String name = blankToNull(req.counter()) != null ? req.counter().trim() : u.getDisplayName() == null || u.getDisplayName().isBlank() ? u.getUsername() : u.getDisplayName();
        save(no, w, req, FactoryRecordMethod.PORTAL, name.length() > 64 ? name.substring(0, 64) : name);
    }

    /** 受托厂不用门户，或者品牌方到厂盘点：按盘点表登记。 */
    @Transactional
    @LocksFirst
    public void submitOffline(CountReq req) {
        String no = docNo.next("DZ", time.today());
        Warehouse w = warehouse(req.warehouseId()).orElseThrow(() -> BizException.notFound("寄存仓"));
        if (blankToNull(req.counter()) == null) {
            throw new BizException("请填写盘点人");
        }
        save(no, w, req, FactoryRecordMethod.OFFLINE, req.counter().trim());
    }

    private Optional<Warehouse> warehouse(Long id) {
        return consignment.warehouses().stream().filter(w -> w.getId().equals(id)).findFirst();
    }

    private void save(String no, Warehouse w, CountReq req, FactoryRecordMethod method, String counter) {
        LocalDate today = time.today();
        if (req.countedOn().isAfter(today) || req.countedOn().isBefore(today.minusDays(MAX_BACKDATE_DAYS))) {
            throw new BizException("盘点日期只能是最近 " + MAX_BACKDATE_DAYS + " 天，不能晚于今天");
        }
        counts.findFirstByWarehouseIdAndStatus(w.getId(), MaterialCountStatus.PENDING).ifPresent(c -> {
            throw new BizException(w.getName() + " 上一次对账 " + c.getCountNo() + " 的差异还没处理，处理完再提交新的");
        });
        LocalDateTime lastMove = txns.findFirstByWarehouseIdOrderByIdDesc(w.getId()).map(StockTxn::getCreatedAt).orElse(null);
        // 同一天对过、之后也没有出入库的是重复提交；之后又发过料的可以再对一次
        counts.findFirstByWarehouseIdAndCountedOnAndStatusOrderByIdDesc(w.getId(), req.countedOn(), MaterialCountStatus.MATCHED)
                .filter(c -> lastMove == null || !lastMove.isAfter(c.getCreatedAt())).ifPresent(c -> {
                    throw new BizException(w.getName() + " 在 " + req.countedOn() + " 已经对过账，结果相符，不用重复提交");
                });
        // 账面取的是现在的数量，盘点那天以后有出入的对不上
        if (lastMove != null && lastMove.toLocalDate().isAfter(req.countedOn())) {
            throw new BizException(req.countedOn() + " 以后 " + w.getName() + " 有过出入库，账面已经变了，请按今天的数量重新盘点");
        }
        List<ConsignmentStock.Line> book = consignment.of(List.of(w));
        Map<Long, LineReq> entered = new HashMap<>();
        for (LineReq l : req.lines()) {
            if (entered.put(l.batchId(), l) != null) {
                throw new BizException("同一批次填了两行，请合并");
            }
        }
        List<String> missing = book.stream().filter(l -> !entered.containsKey(l.batch().getId())).map(l -> l.batch().getBatchNo()).toList();
        if (!missing.isEmpty() || entered.size() != book.size()) {
            throw new BizException("寄存仓里的批次有变化，请刷新料账后重新填写" + (missing.isEmpty() ? "" : "，还缺 " + String.join("、", missing)));
        }
        String extra = blankToNull(req.extraNote());
        if (book.isEmpty() && extra == null) {
            throw new BizException(w.getName() + " 账面没有物料，不用对账。实物有料的，写在“账上没有的料”里");
        }
        OemMaterialCount c = new OemMaterialCount();
        c.setCountNo(no);
        c.setFactoryId(w.getPartnerId());
        c.setWarehouseId(w.getId());
        c.setCountedOn(req.countedOn());
        c.setMethod(method);
        c.setCounter(counter);
        c.setExtraNote(extra);
        c.setBatchCount(book.size());
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        List<String> diffs = book.stream().filter(l -> entered.get(l.batch().getId()).countedQty().compareTo(l.qty()) != 0)
                .map(l -> l.batch().getBatchNo() + " 账面 " + plain(l.qty()) + " 实盘 " + plain(entered.get(l.batch().getId()).countedQty())).toList();
        c.setDiffCount(diffs.size());
        c.setStatus(diffs.isEmpty() && extra == null ? MaterialCountStatus.MATCHED : MaterialCountStatus.PENDING);
        counts.save(c);
        for (ConsignmentStock.Line l : book) {
            LineReq e = entered.get(l.batch().getId());
            OemMaterialCountLine row = new OemMaterialCountLine();
            row.setCountId(c.getId());
            row.setBatchId(l.batch().getId());
            row.setItemId(l.item().getId());
            row.setBookQty(l.qty());
            row.setCountedQty(e.countedQty());
            row.setNote(blankToNull(e.note()));
            countLines.save(row);
        }
        audit.log("寄存物料对账", no, lookup.partner(w.getPartnerId()).getName() + "，" + w.getName() + "，" + req.countedOn() + " 盘点 " + book.size() + " 批，"
                + (diffs.isEmpty() ? "数量相符" : "差异 " + diffs.size() + " 批：" + String.join("；", diffs.stream().limit(20).toList())) + "，盘点人 " + counter, extra);
    }

    /**
     * 处理差异：按实盘调整账面，或者写明核实情况（例如已在委托单上登记损耗）。记在没完工委托单上的料不能直接调少，要先在单子上登记损耗。
     */
    @Transactional
    @LocksFirst
    public void resolve(Long id, ResolveReq req, AppUser signer) {
        OemMaterialCount c = counts.lockById(id).orElseThrow(() -> BizException.notFound("对账记录"));
        if (c.getStatus() != MaterialCountStatus.PENDING) {
            throw new BizException(c.getCountNo() + " " + c.getStatus().getLabel() + "，不用处理，请刷新");
        }
        List<OemMaterialCountLine> diffs = countLines.findByCountIdInOrderByBatchId(List.of(id)).stream()
                .filter(l -> l.getCountedQty().compareTo(l.getBookQty()) != 0).toList();
        Map<Long, ResolveLineReq> entered = new HashMap<>();
        req.lines().forEach(l -> entered.put(l.lineId(), l));
        if (entered.size() != diffs.size() || diffs.stream().anyMatch(l -> !entered.containsKey(l.getId()))) {
            throw new BizException("每个有差异的批次都要选处理方式，请刷新后重新填写");
        }
        String reason = req.note().trim();
        InvDoc doc = null;
        List<String> detail = new ArrayList<>();
        for (OemMaterialCountLine l : diffs) {
            ResolveLineReq e = entered.get(l.getId());
            Batch b = inventory.batch(l.getBatchId());
            String note = blankToNull(e.note());
            if (e.resolution() == MaterialResolution.ADJUST) {
                BigDecimal delta = l.getCountedQty().subtract(l.getBookQty());
                if (doc == null) {
                    doc = adjustDoc(c, reason, signer);
                }
                inventory.change(b, c.getWarehouseId(), delta, TxnType.ADJUST, doc.getDocNo());
                if (delta.signum() < 0) {
                    inventory.requireConsignmentKept(b, c.getWarehouseId());
                }
                InvDocLine row = new InvDocLine();
                row.setDocId(doc.getId());
                row.setBatchId(b.getId());
                row.setItemId(b.getItemId());
                row.setBookQty(l.getBookQty());
                row.setQty(delta);
                docLines.save(row);
                detail.add(b.getBatchNo() + (delta.signum() > 0 ? " 调增 " : " 调减 ") + plain(delta.abs()));
            } else if (e.resolution() == MaterialResolution.EXPLAINED) {
                if (note == null) {
                    throw new BizException("批次 " + b.getBatchNo() + " 不调整账面的，请写明核实情况，例如“已在委托单登记损耗”");
                }
                detail.add(b.getBatchNo() + " 不调整：" + note);
            } else {
                throw new BizException("对账差异只能按实盘调整账面，或写核实说明");
            }
            l.setResolution(e.resolution());
            l.setResolveNote(note);
            countLines.save(l);
        }
        c.setStatus(MaterialCountStatus.RESOLVED);
        c.setResolveNote(reason);
        c.setResolvedBy(signer.getUsername());
        c.setResolvedAt(time.now());
        c.setInvDocNo(doc == null ? null : doc.getDocNo());
        counts.save(c);
        audit.log("处理寄存物料对账差异", c.getCountNo(), lookup.warehouse(c.getWarehouseId()).getName() + "：" + (detail.isEmpty() ? "账上没有的料已核实" : String.join("，", detail))
                + (doc == null ? "" : "，盘点单 " + doc.getDocNo()) + "，签批人 " + signer.getDisplayName(), reason);
    }

    // ---------- 内部 ----------

    private InvDoc adjustDoc(OemMaterialCount c, String reason, AppUser signer) {
        InvDoc doc = new InvDoc();
        doc.setDocNo(docNo.next("AD", time.today()));
        doc.setDocType(InvDocType.ADJUST);
        doc.setFromWhId(c.getWarehouseId());
        String text = "寄存物料对账 " + c.getCountNo() + "：" + reason;
        doc.setReason(text.length() > 300 ? text.substring(0, 300) : text);
        doc.setSignedByName(signer.getDisplayName());
        doc.setCreatedBy(currentUser.usernameOrSystem());
        doc.setCreatedAt(time.now());
        return docs.save(doc);
    }

    private List<CountView> views(List<OemMaterialCount> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<OemMaterialCountLine>> lm = countLines.findByCountIdInOrderByBatchId(list.stream().map(OemMaterialCount::getId).toList()).stream()
                .collect(Collectors.groupingBy(OemMaterialCountLine::getCountId));
        Map<Long, Batch> bm = batches.findAllById(lm.values().stream().flatMap(List::stream).map(OemMaterialCountLine::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        return list.stream().map(c -> new CountView(c.getId(), c.getCountNo(), c.getFactoryId(), pm.get(c.getFactoryId()).getName(), wm.get(c.getWarehouseId()).getName(),
                c.getCountedOn(), c.getMethod().getLabel(), c.getCounter(), c.getExtraNote(), c.getBatchCount(), c.getDiffCount(), c.getStatus(),
                c.getStatus().getLabel(), c.getResolveNote(), c.getResolvedBy(), c.getResolvedAt(), c.getInvDocNo(), c.getCreatedBy(), c.getCreatedAt(),
                lm.getOrDefault(c.getId(), List.of()).stream().map(l -> {
                    Item i = im.get(l.getItemId());
                    return new LineView(l.getId(), l.getBatchId(), bm.get(l.getBatchId()).getBatchNo(), i.getCode(), i.getName(), i.getUnit(), l.getBookQty(),
                            l.getCountedQty(), l.getCountedQty().subtract(l.getBookQty()), l.getNote(),
                            l.getResolution() == null ? null : l.getResolution().getLabel(), l.getResolveNote());
                }).toList())).toList();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
