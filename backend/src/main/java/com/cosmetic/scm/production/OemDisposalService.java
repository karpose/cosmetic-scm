package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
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
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.InvDocType;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MaterialDisposalKind;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InvDoc;
import com.cosmetic.scm.inventory.InvDocLine;
import com.cosmetic.scm.inventory.InvDocLineRepository;
import com.cosmetic.scm.inventory.InvDocRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 留在受托厂的余料：退回自有仓（调拨单），或在受托厂销毁（报废单，质量部门签批，写明方式和见证人，传销毁证明）。
 * 只能处理余料；记在没完工委托单上的，先在单子上退回或登记损耗。
 */
@Service
@RequiredArgsConstructor
public class OemDisposalService {

    private final OemMaterialDisposalRepository disposals;
    private final ConsignmentStock consignment;
    private final InventoryService inventory;
    private final InvDocRepository docs;
    private final InvDocLineRepository docLines;
    private final BatchRepository batches;
    private final AttachmentRepository attachments;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record LineReq(@NotNull(message = "请选择批次") Long batchId,
                          @NotNull(message = "请填写数量") @Positive(message = "数量必须大于 0") @Qty BigDecimal qty) {
    }

    public record ReturnReq(@NotNull(message = "请选择寄存仓") Long warehouseId,
                            @NotNull(message = "请选择退回的仓库") Long toWarehouseId,
                            @NotNull(message = "请选择到货日期") LocalDate handledOn,
                            @NotBlank(message = "请填写退回原因") @Size(max = 200, message = "退回原因最多 200 个字") String reason,
                            @NotEmpty(message = "请至少选一批") @Size(max = 200, message = "一次最多 200 批") List<@Valid @NotNull LineReq> lines) {
    }

    public record DestroyReq(@NotNull(message = "请选择寄存仓") Long warehouseId,
                             @NotNull(message = "请选择销毁日期") LocalDate handledOn,
                             @NotBlank(message = "请填写销毁原因") @Size(max = 200, message = "销毁原因最多 200 个字") String reason,
                             @NotBlank(message = "请填写销毁方式") @Size(max = 300, message = "销毁方式最多 300 个字") String methodNote,
                             @NotBlank(message = "请填写见证人") @Size(max = 100, message = "见证人最多 100 个字") String witness,
                             @NotEmpty(message = "请至少选一批") @Size(max = 200, message = "一次最多 200 批") List<@Valid @NotNull LineReq> lines,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    public record LineView(String batchNo, String itemCode, String itemName, String unit, BigDecimal qty) {
    }

    /** proofMissing：销毁了还没传销毁证明。 */
    public record DisposalView(Long id, String disposalNo, MaterialDisposalKind kind, String kindLabel, Long factoryId, String factoryName, String warehouseName,
                               String toWarehouseName, String invDocNo, LocalDate handledOn, String reason, String methodNote, String witness,
                               String signedByName, String createdBy, LocalDateTime createdAt, boolean proofMissing, List<LineView> lines) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public List<DisposalView> recent() {
        return views(disposals.findTop200ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<DisposalView> between(LocalDate from, LocalDate to) {
        return views(disposals.findByHandledOnBetweenOrderById(from, to));
    }

    /** 销毁了还没传证明的。 */
    @Transactional(readOnly = true)
    public List<DisposalView> proofMissing() {
        List<OemMaterialDisposal> list = disposals.findByKindOrderById(MaterialDisposalKind.DESTROY);
        Set<Long> withFiles = withFiles(list);
        return views(list.stream().filter(d -> !withFiles.contains(d.getId())).toList());
    }

    // ---------- 写操作 ----------

    @Transactional
    @LocksFirst
    public void returnToOwn(ReturnReq req) {
        String no = docNo.next("YL", time.today());
        Warehouse from = warehouse(req.warehouseId());
        Warehouse to = lookup.warehouse(req.toWarehouseId());
        if (to.getKind() != WarehouseKind.OWN) {
            throw new BizException("余料只能退回自有仓");
        }
        InvDoc doc = doc("TR", InvDocType.TRANSFER, from, to, no + " 余料退回：" + req.reason().trim(), null);
        String detail = move(from, to, req.handledOn(), req.lines(), doc, TxnType.TRANSFER);
        save(no, MaterialDisposalKind.RETURN, from, doc, req.handledOn(), req.reason(), null, null, null);
        audit.log("受托厂余料退回", no, from.getName() + " → " + to.getName() + "：" + detail + "，调拨单 " + doc.getDocNo(), req.reason().trim());
    }

    @Transactional
    @LocksFirst
    public void destroy(DestroyReq req, AppUser signer) {
        String no = docNo.next("YL", time.today());
        Warehouse from = warehouse(req.warehouseId());
        InvDoc doc = doc("SC", InvDocType.SCRAP, from, null, no + " 余料销毁：" + req.reason().trim(), signer.getDisplayName());
        String detail = move(from, null, req.handledOn(), req.lines(), doc, TxnType.SCRAP);
        save(no, MaterialDisposalKind.DESTROY, from, doc, req.handledOn(), req.reason(), req.methodNote().trim(), req.witness().trim(), signer.getDisplayName());
        audit.log("受托厂余料销毁", no, from.getName() + "：" + detail + "，方式 " + req.methodNote().trim() + "，见证人 " + req.witness().trim()
                + "，报废单 " + doc.getDocNo() + "，签批人 " + signer.getDisplayName(), req.reason().trim());
    }

    // ---------- 内部 ----------

    private Warehouse warehouse(Long id) {
        return consignment.warehouses().stream().filter(w -> w.getId().equals(id)).findFirst()
                .orElseThrow(() -> new BizException("请选择受托厂的寄存仓"));
    }

    /** 按批次 id 顺序扣，几个人同时处理时不会互相等成死锁。 */
    private String move(Warehouse from, Warehouse to, LocalDate handledOn, List<LineReq> lines, InvDoc doc, TxnType type) {
        if (handledOn.isAfter(time.today())) {
            throw new BizException("处理日期不能晚于今天");
        }
        Set<Long> seen = new HashSet<>();
        StringBuilder detail = new StringBuilder();
        for (LineReq l : lines.stream().sorted(Comparator.comparing(LineReq::batchId)).toList()) {
            Batch b = inventory.batch(l.batchId());
            if (!seen.add(b.getId())) {
                throw new BizException("批次 " + b.getBatchNo() + " 填了两行，请合并");
            }
            if (lookup.item(b.getItemId()).getItemType() == ItemType.FG) {
                throw new BizException("批次 " + b.getBatchNo() + " 是成品，请在库存作业里处理");
            }
            inventory.change(b, from.getId(), l.qty().negate(), type, doc.getDocNo());
            inventory.requireConsignmentKept(b, from.getId());
            if (to != null) {
                inventory.change(b, to.getId(), l.qty(), type, doc.getDocNo());
            }
            InvDocLine row = new InvDocLine();
            row.setDocId(doc.getId());
            row.setBatchId(b.getId());
            row.setItemId(b.getItemId());
            row.setQty(l.qty());
            docLines.save(row);
            detail.append(detail.isEmpty() ? "" : "，").append(b.getBatchNo()).append("×").append(plain(l.qty()));
        }
        return detail.toString();
    }

    private InvDoc doc(String prefix, InvDocType type, Warehouse from, Warehouse to, String reason, String signer) {
        InvDoc doc = new InvDoc();
        doc.setDocNo(docNo.next(prefix, time.today()));
        doc.setDocType(type);
        doc.setFromWhId(from.getId());
        doc.setToWhId(to == null ? null : to.getId());
        doc.setReason(reason);
        doc.setSignedByName(signer);
        doc.setCreatedBy(currentUser.usernameOrSystem());
        doc.setCreatedAt(time.now());
        return docs.save(doc);
    }

    private void save(String no, MaterialDisposalKind kind, Warehouse from, InvDoc doc, LocalDate handledOn, String reason, String methodNote, String witness, String signer) {
        OemMaterialDisposal d = new OemMaterialDisposal();
        d.setDisposalNo(no);
        d.setKind(kind);
        d.setFactoryId(from.getPartnerId());
        d.setWarehouseId(from.getId());
        d.setInvDocId(doc.getId());
        d.setHandledOn(handledOn);
        d.setReason(reason.trim());
        d.setMethodNote(methodNote);
        d.setWitness(witness);
        d.setSignedByName(signer);
        d.setCreatedBy(currentUser.usernameOrSystem());
        d.setCreatedAt(time.now());
        disposals.save(d);
    }

    private Set<Long> withFiles(List<OemMaterialDisposal> list) {
        return list.isEmpty() ? Set.of()
                : new HashSet<>(attachments.findOwnerIdsWithFiles(OwnerType.OEM_DISPOSAL, list.stream().map(OemMaterialDisposal::getId).toList()));
    }

    private List<DisposalView> views(List<OemMaterialDisposal> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<Long> withFiles = withFiles(list);
        Map<Long, InvDoc> dm = docs.findAllById(list.stream().map(OemMaterialDisposal::getInvDocId).toList()).stream()
                .collect(Collectors.toMap(InvDoc::getId, Function.identity()));
        Map<Long, List<InvDocLine>> lm = docLines.findByDocIdIn(dm.keySet()).stream().collect(Collectors.groupingBy(InvDocLine::getDocId));
        Map<Long, Batch> bm = batches.findAllById(lm.values().stream().flatMap(List::stream).map(InvDocLine::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        return list.stream().map(d -> {
            InvDoc doc = dm.get(d.getInvDocId());
            return new DisposalView(d.getId(), d.getDisposalNo(), d.getKind(), d.getKind().getLabel(), d.getFactoryId(), pm.get(d.getFactoryId()).getName(),
                    wm.get(d.getWarehouseId()).getName(), doc.getToWhId() == null ? null : wm.get(doc.getToWhId()).getName(), doc.getDocNo(), d.getHandledOn(),
                    d.getReason(), d.getMethodNote(), d.getWitness(), d.getSignedByName(), d.getCreatedBy(), d.getCreatedAt(),
                    d.getKind() == MaterialDisposalKind.DESTROY && !withFiles.contains(d.getId()),
                    lm.getOrDefault(doc.getId(), List.of()).stream().map(l -> {
                        Item i = im.get(l.getItemId());
                        return new LineView(bm.get(l.getBatchId()).getBatchNo(), i.getCode(), i.getName(), i.getUnit(), l.getQty());
                    }).toList());
        }).toList();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
