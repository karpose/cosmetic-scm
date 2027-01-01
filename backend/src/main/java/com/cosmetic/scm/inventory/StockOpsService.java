package com.cosmetic.scm.inventory;

import com.cosmetic.scm.common.Qty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.DeviationLevel;
import com.cosmetic.scm.domain.InvDocStatus;
import com.cosmetic.scm.domain.InvDocType;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.qms.Deviation;
import com.cosmetic.scm.qms.DeviationRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 库存作业：仓间调拨、盘点调整、报废出库。
 * 数量变化全部通过 InventoryService，单据、流水、审计在同一事务内写入。
 * 退货隔离区的货只能走退货处置，这里一律不接受。
 */
@Service
@RequiredArgsConstructor
public class StockOpsService {

    private final InvDocRepository docs;
    private final InvDocLineRepository docLines;
    private final BatchRepository batches;
    private final StockRepository stocks;
    private final InventoryService inventory;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final DeviationService deviations;
    private final DeviationRepository deviationRepo;
    private final UserRepository users;

    public record QtyLineReq(@NotNull Long batchId, @NotNull @Positive @Qty BigDecimal qty) {
    }

    public record CountLineReq(@NotNull Long batchId, @NotNull @PositiveOrZero @Qty BigDecimal countedQty) {
    }

    public record TransferReq(@NotNull Long fromWarehouseId, @NotNull Long toWarehouseId,
                              @NotBlank(message = "请填写调拨原因") @Size(max = 300) String reason,
                              @NotEmpty(message = "至少一行") @Valid List<QtyLineReq> lines) {
    }

    public record AdjustReq(@NotNull Long warehouseId,
                            @NotBlank(message = "请填写盘点说明") @Size(max = 300) String reason,
                            @NotEmpty(message = "至少一行") @Valid List<CountLineReq> lines,
                            Boolean submitForApproval,
                            Boolean createDeviationOnLoss) {
        public AdjustReq(Long warehouseId, String reason, List<CountLineReq> lines) {
            this(warehouseId, reason, lines, false, false);
        }
    }

    public record ApproveReq(@Size(max = 300) String note, Boolean createDeviationOnLoss) {
        public ApproveReq(String note) {
            this(note, false);
        }
    }

    public record ScrapReq(@NotNull Long warehouseId,
                           @NotBlank(message = "请填写报废原因") @Size(max = 300) String reason,
                           @NotEmpty(message = "至少一行") @Valid List<QtyLineReq> lines,
                           @NotBlank(message = "请输入签批密码") String password,
                           @Size(max = 100) String disposalMethod,
                           @Size(max = 64) String witnessName,
                           Long deviationId) {
        public ScrapReq(Long warehouseId, String reason, List<QtyLineReq> lines, String password) {
            this(warehouseId, reason, lines, password, null, null, null);
        }
    }

    public record DocLineView(Long batchId, String batchNo, String itemCode, String itemName, String unit,
                              BigDecimal bookQty, BigDecimal qty) {
    }

    public record DocView(Long id, String docNo, InvDocType docType, String docTypeLabel,
                          InvDocStatus status, String statusLabel,
                          Long fromWarehouseId, String fromWarehouseName,
                          Long toWarehouseId, String toWarehouseName,
                          String reason, String signedByName,
                          String approvedBy, LocalDateTime approvedAt, String approveNote,
                          String disposalMethod, String witnessName,
                          Long deviationId, String deviationNo,
                          String createdBy, LocalDateTime createdAt, List<DocLineView> lines) {
    }

    @Transactional(readOnly = true)
    public List<DocView> list() {
        return toViews(docs.findTop300ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<DocView> listAll() {
        return toViews(docs.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public DocView get(Long id) {
        InvDoc doc = docs.findById(id).orElseThrow(() -> BizException.notFound("库存作业单"));
        return single(doc);
    }

    @Transactional
    public DocView transfer(TransferReq req) {
        Warehouse from = usable(req.fromWarehouseId());
        Warehouse to = usable(req.toWarehouseId());
        if (from.getId().equals(to.getId())) {
            throw new BizException("调出仓和调入仓不能相同");
        }
        boolean toExternal = to.getKind() == WarehouseKind.PLATFORM
                || to.getKind() == WarehouseKind.THIRD_PARTY
                || to.getKind() == WarehouseKind.OEM;
        boolean qaOrAdmin = currentUser.find()
                .map(u -> u.hasRole(Role.QA) || u.hasRole(Role.QSO) || u.hasRole(Role.ADMIN))
                .orElse(false);
        LocalDate today = time.today();

        InvDoc doc = newDoc("TR", InvDocType.TRANSFER, InvDocStatus.COMPLETED, from, to, req.reason());
        List<String> detail = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (QtyLineReq l : req.lines()) {
            Batch b = distinctBatch(l.batchId(), seen);
            if (toExternal) {
                if (b.getStatus() != BatchStatus.RELEASED) {
                    throw new BizException("批次 " + b.getBatchNo() + " 当前状态为“" + b.getStatus().getLabel()
                            + "”，未放行不能调入" + to.getKind().getLabel() + "（" + to.getName() + "）");
                }
                if (ShelfLife.isExpired(b.getExpDate(), today)) {
                    throw new BizException("批次 " + b.getBatchNo() + " 已过有效期（" + b.getExpDate()
                            + "），不能调入" + to.getKind().getLabel() + "（" + to.getName() + "）");
                }
            } else if ((b.getStatus() == BatchStatus.FROZEN || b.getStatus() == BatchStatus.REJECTED) && !qaOrAdmin) {
                throw new BizException("批次 " + b.getBatchNo() + " 当前为“" + b.getStatus().getLabel()
                        + "”，冻结或不合格品移仓须由质量部门或管理员操作");
            }
            inventory.change(b, from.getId(), l.qty().negate(), TxnType.TRANSFER, doc.getDocNo());
            keepConsignment(from, b);
            inventory.change(b, to.getId(), l.qty(), TxnType.TRANSFER, doc.getDocNo());
            saveLine(doc, b, null, l.qty());
            detail.add(b.getBatchNo() + "×" + plain(l.qty()));
        }
        audit.log("仓间调拨", doc.getDocNo(), from.getName() + " → " + to.getName() + "：" + String.join("，", detail),
                doc.getReason());
        return single(doc);
    }

    @Transactional
    public DocView adjust(AdjustReq req) {
        Warehouse wh = usable(req.warehouseId());
        boolean twoStep = Boolean.TRUE.equals(req.submitForApproval());
        if (twoStep) {
            return submitAdjustForApproval(wh, req);
        }
        InvDoc doc = newDoc("AD", InvDocType.ADJUST, InvDocStatus.COMPLETED, wh, null, req.reason());
        List<String> detail = new ArrayList<>();
        List<String> losses = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (CountLineReq l : req.lines()) {
            Batch b = distinctBatch(l.batchId(), seen);
            BigDecimal delta = inventory.adjustTo(b, wh.getId(), l.countedQty(), doc.getDocNo());
            if (delta.signum() != 0) {
                if (delta.signum() < 0) {
                    keepConsignment(wh, b);
                    losses.add(b.getBatchNo() + " 盘亏 " + plain(delta.abs()));
                }
                saveLine(doc, b, l.countedQty().subtract(delta), delta);
                detail.add(b.getBatchNo() + (delta.signum() > 0 ? " 盘盈 " : " 盘亏 ") + plain(delta.abs()));
            }
        }
        if (detail.isEmpty()) {
            throw new BizException("实盘数量与账面一致，无需调整");
        }
        if (!losses.isEmpty() && Boolean.TRUE.equals(req.createDeviationOnLoss())) {
            Deviation dv = deviations.createForStorage(doc.getDocNo(), DeviationLevel.MINOR, time.today(),
                    "盘点盘亏：" + wh.getName() + "（" + doc.getDocNo() + "）",
                    "盘点调整发现盘亏：" + String.join("，", losses) + "；说明：" + doc.getReason());
            doc.setDeviationId(dv.getId());
            docs.save(doc);
        }
        audit.log("盘点调整", doc.getDocNo(), wh.getName() + "：" + String.join("，", detail), doc.getReason());
        return single(doc);
    }

    private DocView submitAdjustForApproval(Warehouse wh, AdjustReq req) {
        InvDoc doc = newDoc("AD", InvDocType.ADJUST, InvDocStatus.PENDING_APPROVAL, wh, null, req.reason());
        List<String> detail = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        Map<Long, BigDecimal> bookByBatch = stocks.findByWarehouseIdAndQtyGreaterThan(wh.getId(), BigDecimal.ZERO).stream()
                .collect(Collectors.toMap(Stock::getBatchId, Stock::getQty, BigDecimal::add));
        for (CountLineReq l : req.lines()) {
            Batch b = distinctBatch(l.batchId(), seen);
            BigDecimal book = bookByBatch.get(b.getId());
            if (book == null) {
                throw new BizException("批次 " + b.getBatchNo() + " 在该仓没有库存记录，不能盘点");
            }
            BigDecimal delta = l.countedQty().subtract(book);
            if (delta.signum() != 0) {
                saveLine(doc, b, book, delta);
                detail.add(b.getBatchNo() + (delta.signum() > 0 ? " 盘盈 " : " 盘亏 ") + plain(delta.abs()));
            }
        }
        if (detail.isEmpty()) {
            throw new BizException("实盘数量与账面一致，无需提交盘点调整");
        }
        audit.log("提交盘点复核", doc.getDocNo(), wh.getName() + "（待复核）：" + String.join("，", detail), doc.getReason());
        return single(doc);
    }

    /** 盘点复核通过：执行职责分离（复核人 != 制单人），真正落库并写入流水；盘亏可选自动立偏差。 */
    @LocksFirst
    @Transactional
    public DocView approveAdjust(Long id, ApproveReq req) {
        InvDoc doc = docs.lockById(id).orElseThrow(() -> BizException.notFound("库存作业单"));
        if (doc.getDocType() != InvDocType.ADJUST || doc.getStatus() != InvDocStatus.PENDING_APPROVAL) {
            throw new BizException("单据 " + doc.getDocNo() + " 不是待复核的盘点单，不能复核");
        }
        String me = currentUser.usernameOrSystem();
        if (me.equals(doc.getCreatedBy())) {
            throw new BizException("盘点复核须执行职责分离，制单人不能复核自己的盘点单");
        }
        Warehouse wh = usable(doc.getFromWhId());
        List<InvDocLine> lines = docLines.findByDocIdIn(List.of(doc.getId()));
        List<String> detail = new ArrayList<>();
        List<String> losses = new ArrayList<>();
        for (InvDocLine l : lines) {
            Batch b = inventory.batch(l.getBatchId());
            BigDecimal targetCounted = l.getBookQty().add(l.getQty());
            BigDecimal delta = inventory.adjustTo(b, wh.getId(), targetCounted, doc.getDocNo());
            if (delta.signum() < 0) {
                keepConsignment(wh, b);
                losses.add(b.getBatchNo() + " 盘亏 " + plain(delta.abs()));
            }
            if (delta.signum() != 0) {
                detail.add(b.getBatchNo() + (delta.signum() > 0 ? " 盘盈 " : " 盘亏 ") + plain(delta.abs()));
            }
        }
        doc.setStatus(InvDocStatus.COMPLETED);
        doc.setApprovedBy(me);
        doc.setApprovedAt(time.now());
        doc.setApproveNote(blankToNull(req == null ? null : req.note()));
        if (!losses.isEmpty() && req != null && Boolean.TRUE.equals(req.createDeviationOnLoss())) {
            Deviation dv = deviations.createForStorage(doc.getDocNo(), DeviationLevel.MINOR, time.today(),
                    "盘点盘亏：" + wh.getName() + "（" + doc.getDocNo() + "）",
                    "盘点复核确认盘亏：" + String.join("，", losses) + "；说明：" + doc.getReason());
            doc.setDeviationId(dv.getId());
        }
        docs.save(doc);
        audit.log("盘点复核通过", doc.getDocNo(), wh.getName() + "：" + String.join("，", detail), doc.getApproveNote());
        return single(doc);
    }

    /** 盘点复核驳回：不改动库存，仅标记单据为已驳回。 */
    @LocksFirst
    @Transactional
    public DocView rejectAdjust(Long id, ApproveReq req) {
        InvDoc doc = docs.lockById(id).orElseThrow(() -> BizException.notFound("库存作业单"));
        if (doc.getDocType() != InvDocType.ADJUST || doc.getStatus() != InvDocStatus.PENDING_APPROVAL) {
            throw new BizException("单据 " + doc.getDocNo() + " 不是待复核的盘点单，不能驳回");
        }
        String me = currentUser.usernameOrSystem();
        if (me.equals(doc.getCreatedBy())) {
            throw new BizException("制单人不能驳回自己的盘点单，请由复核人处理");
        }
        String note = blankToNull(req == null ? null : req.note());
        if (note == null) {
            throw new BizException("请填写驳回原因");
        }
        doc.setStatus(InvDocStatus.REJECTED);
        doc.setApprovedBy(me);
        doc.setApprovedAt(time.now());
        doc.setApproveNote(note);
        docs.save(doc);
        audit.log("盘点复核驳回", doc.getDocNo(), "驳回人 " + me, note);
        return single(doc);
    }

    /** 报废是质量决定，须质量人员再次输入密码签批。 */
    @Transactional
    public DocView scrap(ScrapReq req, AppUser signer) {
        Warehouse wh = usable(req.warehouseId());
        if (req.deviationId() != null && !deviationRepo.existsById(req.deviationId())) {
            throw BizException.notFound("关联偏差");
        }
        InvDoc doc = newDoc("SC", InvDocType.SCRAP, InvDocStatus.COMPLETED, wh, null, req.reason());
        doc.setSignedByName(signer.getDisplayName());
        doc.setDisposalMethod(blankToNull(req.disposalMethod()));
        doc.setWitnessName(blankToNull(req.witnessName()));
        doc.setDeviationId(req.deviationId());
        docs.save(doc);
        List<String> detail = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (QtyLineReq l : req.lines()) {
            Batch b = distinctBatch(l.batchId(), seen);
            inventory.change(b, wh.getId(), l.qty().negate(), TxnType.SCRAP, doc.getDocNo());
            keepConsignment(wh, b);
            saveLine(doc, b, null, l.qty());
            detail.add(b.getBatchNo() + "×" + plain(l.qty()));
        }
        String extra = (doc.getDisposalMethod() == null ? "" : "，销毁方式 " + doc.getDisposalMethod())
                + (doc.getWitnessName() == null ? "" : "，监销人 " + doc.getWitnessName());
        audit.log("报废出库", doc.getDocNo(), wh.getName() + "：" + String.join("，", detail) + "，签批人 "
                + signer.getDisplayName() + extra, doc.getReason());
        return single(doc);
    }

    /** 受托厂寄存仓：记在没完工委托单上的料不能从这里动。 */
    private void keepConsignment(Warehouse w, Batch b) {
        if (w.getKind() == WarehouseKind.OEM) {
            inventory.requireConsignmentKept(b, w.getId());
        }
    }

    private Warehouse usable(Long warehouseId) {
        Warehouse w = lookup.warehouse(warehouseId);
        if (!w.isActive()) {
            throw new BizException(w.getName() + " 已停用，不能执行库存作业");
        }
        if (w.getKind() == WarehouseKind.RETURN) {
            throw new BizException(w.getName() + " 的货请在“销售退货”里逐行处置");
        }
        return w;
    }

    private Batch distinctBatch(Long batchId, Set<Long> seen) {
        Batch b = inventory.batch(batchId);
        if (!seen.add(b.getId())) {
            throw new BizException("批次 " + b.getBatchNo() + " 重复，请合并为一行");
        }
        return b;
    }

    private InvDoc newDoc(String prefix, InvDocType type, InvDocStatus status, Warehouse from, Warehouse to, String reason) {
        InvDoc doc = new InvDoc();
        doc.setDocNo(docNo.next(prefix, time.today()));
        doc.setDocType(type);
        doc.setStatus(status);
        doc.setFromWhId(from.getId());
        doc.setToWhId(to == null ? null : to.getId());
        doc.setReason(reason.trim());
        doc.setCreatedBy(currentUser.usernameOrSystem());
        doc.setCreatedAt(time.now());
        return docs.save(doc);
    }

    private void saveLine(InvDoc doc, Batch b, BigDecimal bookQty, BigDecimal qty) {
        InvDocLine line = new InvDocLine();
        line.setDocId(doc.getId());
        line.setBatchId(b.getId());
        line.setItemId(b.getItemId());
        line.setBookQty(bookQty);
        line.setQty(qty);
        docLines.save(line);
    }

    private DocView single(InvDoc doc) {
        return toViews(List.of(doc)).get(0);
    }

    private List<DocView> toViews(List<InvDoc> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<InvDocLine> lines = docLines.findByDocIdIn(list.stream().map(InvDoc::getId).toList());
        Map<Long, List<InvDocLine>> lm = lines.stream().collect(Collectors.groupingBy(InvDocLine::getDocId));
        Map<Long, Batch> bm = batches.findAllById(lines.stream().map(InvDocLine::getBatchId).distinct().toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, String> devNos = deviationRepo.findAllById(list.stream().map(InvDoc::getDeviationId)
                .filter(java.util.Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Deviation::getId, Deviation::getDeviationNo));
        Map<String, String> userNames = users.findAll().stream().collect(Collectors.toMap(
                AppUser::getUsername,
                u -> u.getDisplayName() != null && !u.getDisplayName().isBlank() ? u.getDisplayName() : u.getUsername(),
                (a, b) -> a));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        return list.stream().map(d -> {
            Warehouse from = wm.get(d.getFromWhId());
            Warehouse to = d.getToWhId() == null ? null : wm.get(d.getToWhId());
            InvDocStatus st = d.getStatus() == null ? InvDocStatus.COMPLETED : d.getStatus();
            List<DocLineView> lv = lm.getOrDefault(d.getId(), List.of()).stream().map(l -> {
                Item i = im.get(l.getItemId());
                return new DocLineView(l.getBatchId(), bm.get(l.getBatchId()).getBatchNo(), i.getCode(), i.getName(),
                        i.getUnit(), l.getBookQty(), l.getQty());
            }).toList();
            return new DocView(d.getId(), d.getDocNo(), d.getDocType(), d.getDocType().getLabel(),
                    st, st.getLabel(),
                    from.getId(), from.getName(), to == null ? null : to.getId(), to == null ? null : to.getName(),
                    d.getReason(), d.getSignedByName(),
                    d.getApprovedBy() == null ? null : userNames.getOrDefault(d.getApprovedBy(), d.getApprovedBy()),
                    d.getApprovedAt(), d.getApproveNote(),
                    d.getDisposalMethod(), d.getWitnessName(),
                    d.getDeviationId(), d.getDeviationId() == null ? null : devNos.get(d.getDeviationId()),
                    userNames.getOrDefault(d.getCreatedBy(), d.getCreatedBy()),
                    d.getCreatedAt(), lv);
        }).toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
