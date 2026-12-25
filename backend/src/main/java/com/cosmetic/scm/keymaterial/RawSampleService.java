package com.cosmetic.scm.keymaterial;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.KeyMaterialStatus;
import com.cosmetic.scm.domain.RetainStatus;
import com.cosmetic.scm.domain.RetainTxnType;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.KeyMaterialRule;
import com.cosmetic.scm.domain.rules.KeyMaterialRule.State;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 关键原料留样（GMP 第三十条第二款）：质量部门取样检验时留下，数量从库存扣，印标签，保存期满后处理。
 * 写操作第一句锁批次，和检验放行、批次更正串行。
 */
@Service
@RequiredArgsConstructor
public class RawSampleService {

    /** 还能留样的批次；已经判不合格的不用再留。 */
    private static final Set<BatchStatus> SAMPLEABLE = Set.of(BatchStatus.QUARANTINE, BatchStatus.RELEASED, BatchStatus.FROZEN);

    private final RawSampleRepository samples;
    private final RawSampleTxnRepository txns;
    private final KeyMaterialRepository entries;
    private final KeyMaterials checks;
    private final BatchRepository batches;
    private final InventoryService inventory;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** makerName：批次上没登记生产企业时必填；retainUntil：不填按目录算，填了不能更早。 */
    public record TakeReq(@NotNull(message = "请填写留样数量") @Positive(message = "留样数量要大于 0") @Qty BigDecimal qty,
                          @NotNull(message = "请选择从哪个仓扣") Long warehouseId,
                          @NotBlank(message = "请填写存放位置") @Size(max = 100, message = "存放位置最多 100 字") String location,
                          @Size(max = 100, message = "生产企业名称最多 100 字") String makerName,
                          LocalDate retainUntil,
                          @AssertTrue(message = "请确认留样已经密封、贴好标签") boolean sealed) {
    }

    public record UseReq(@NotNull(message = "请填写领用数量") @Positive(message = "领用数量要大于 0") @Qty BigDecimal qty,
                         @NotBlank(message = "请填写领用原因") @Size(max = 300) String reason) {
    }

    public record DestroyReq(@NotBlank(message = "请填写销毁方式和监督人") @Size(max = 300) String reason, @NotBlank(message = "请输入签批密码") String password) {
    }

    public record VoidReq(@NotBlank(message = "请写明作废原因") @Size(max = 300) String reason) {
    }

    public record TxnView(Long id, String typeLabel, BigDecimal qty, String reason, String doneBy, LocalDateTime doneAt) {
    }

    /** expired：保存期已满，可以销毁。有效期和生产日期取批次现在的，更正过的跟着变。 */
    public record SampleView(Long id, String sampleNo, Long batchId, String batchNo, String extBatchNo, String itemCode, String itemName, String unit,
                             String supplierName, String makerName, String spec, String storageReq, LocalDate mfgDate, LocalDate expDate, BigDecimal qty, BigDecimal remainingQty,
                             String warehouseName, String location, LocalDate retainUntil, boolean expired, RetainStatus status, String statusLabel,
                             String createdBy, LocalDateTime createdAt, boolean voided, String voidReason, String voidedBy, LocalDateTime voidedAt, List<TxnView> txns) {
    }

    /** 该留样还没留的批次。 */
    public record MissingRow(Long batchId, String batchNo, String itemCode, String itemName, String supplierName, String extBatchNo, LocalDateTime receivedAt,
                             String batchStatusLabel, BigDecimal minQty, String unit) {
    }

    public record Ledger(boolean required, List<MissingRow> missing, List<SampleView> rows) {
    }

    /** 一批要不要留样、留了没有。listed 为假是不在关键原料目录内；state 为空是不要求（期初批次可以自愿留）。minUntil 按目录算的保存期限，没有有效期的为空。 */
    public record BatchCheck(Long batchId, String batchNo, String itemName, String unit, boolean listed, State state, String stateLabel, boolean required,
                             boolean canTake, BigDecimal minQty, String qtyBasis, String spec, String storageReq, int keepMonths, String makerName, LocalDate minUntil,
                             SampleView sample) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public Ledger ledger() {
        return new Ledger(checks.required(), missing(), views(samples.findTop300ByOrderByIdDesc()));
    }

    @Transactional(readOnly = true)
    public List<MissingRow> missing() {
        List<Batch> list = checks.missing();
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, KeyMaterial> listed = entries.findByStatusOrderById(KeyMaterialStatus.APPROVED).stream().collect(Collectors.toMap(KeyMaterial::getItemId, k -> k));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(b -> {
            Item i = im.get(b.getItemId());
            Partner p = b.getPartnerId() == null ? null : pm.get(b.getPartnerId());
            return new MissingRow(b.getId(), b.getBatchNo(), i.getCode(), i.getName(), p == null ? null : p.getName(), b.getExtBatchNo(), b.getCreatedAt(),
                    b.getStatus().getLabel(), listed.get(i.getId()).getMinQty(), i.getUnit());
        }).toList();
    }

    /** 保存期已满、还没处理的留样。 */
    @Transactional(readOnly = true)
    public List<SampleView> expired() {
        return views(samples.findByStatusAndDupKeyIsNotNullAndRetainUntilBeforeOrderByRetainUntil(RetainStatus.HELD, time.today()));
    }

    @Transactional(readOnly = true)
    public List<SampleView> exportRows(LocalDate from, LocalDate to) {
        return views(samples.findByCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderById(from.atStartOfDay(), to.plusDays(1).atStartOfDay()));
    }

    @Transactional(readOnly = true)
    public BatchCheck check(Long batchId) {
        return check(batches.findById(batchId).orElseThrow(() -> BizException.notFound("批次")));
    }

    private BatchCheck check(Batch b) {
        Item item = lookup.item(b.getItemId());
        KeyMaterial k = entries.findFirstByItemIdAndStatus(item.getId(), KeyMaterialStatus.APPROVED).orElse(null);
        RawSample s = samples.findByDupKey(b.getId()).orElse(null);
        State state = checks.status(b);
        SampleView view = s == null ? null : views(List.of(s)).get(0);
        if (k == null) {
            return new BatchCheck(b.getId(), b.getBatchNo(), item.getName(), item.getUnit(), false, null, null, checks.required(), false,
                    null, null, null, null, 0, b.getMakerName(), null, view);
        }
        return new BatchCheck(b.getId(), b.getBatchNo(), item.getName(), item.getUnit(), true, state, state == null ? null : state.getLabel(), checks.required(),
                s == null && SAMPLEABLE.contains(b.getStatus()), k.getMinQty(), k.getQtyBasis(), k.getSpec(), k.getStorageReq(), k.getKeepMonths(), b.getMakerName(),
                KeyMaterialRule.minUntil(b.getExpDate(), k.getKeepMonths()), view);
    }

    // ---------- 登记、领用、销毁、作废 ----------

    @LocksFirst
    @Transactional
    public BatchCheck take(Long batchId, TakeReq req) {
        Batch b = lockBatch(batchId);
        Item item = lookup.item(b.getItemId());
        KeyMaterial k = entries.findFirstByItemIdAndStatus(item.getId(), KeyMaterialStatus.APPROVED)
                .orElseThrow(() -> new BizException(item.getName() + " 不在关键原料目录内，请先登记并签批"));
        if (!SAMPLEABLE.contains(b.getStatus())) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，不能登记留样");
        }
        if (samples.findByDupKey(batchId).isPresent()) {
            throw new BizException("批次 " + b.getBatchNo() + " 已经登记过留样；登记错了的先作废再重新登记");
        }
        if (!KeyMaterialRule.enough(req.qty(), k.getMinQty())) {
            throw new BizException("目录要求每批至少留 " + plain(k.getMinQty()) + " " + item.getUnit() + "（" + k.getQtyBasis() + "），现在只填了 " + plain(req.qty()));
        }
        String maker = b.getMakerName() != null ? b.getMakerName() : blankToNull(req.makerName());
        if (maker == null) {
            throw new BizException("批次 " + b.getBatchNo() + " 没有登记生产企业，留样标签要写，请填写");
        }
        LocalDate until = until(b, k, req.retainUntil());
        Warehouse w = lookup.warehouse(req.warehouseId());
        if (w.getKind() == WarehouseKind.RETURN) {
            throw new BizException("不能从退货隔离区取留样");
        }
        inventory.change(b, w.getId(), req.qty().negate(), TxnType.RETAIN, b.getBatchNo());
        inventory.requireConsignmentKept(b, w.getId());

        RawSample s = new RawSample();
        s.setSampleNo(docNo.next("KS", time.today()));
        s.setBatchId(batchId);
        s.setDupKey(batchId);
        s.setEntryId(k.getId());
        s.setQty(req.qty());
        s.setRemainingQty(req.qty());
        s.setWarehouseId(w.getId());
        s.setLocation(req.location().trim());
        s.setMakerName(maker);
        s.setSpec(k.getSpec());
        s.setStorageReq(k.getStorageReq());
        s.setKeepMonths(k.getKeepMonths());
        s.setRetainUntil(until);
        s.setStatus(RetainStatus.HELD);
        s.setCreatedBy(currentUser.usernameOrSystem());
        s.setCreatedAt(time.now());
        samples.save(s);
        audit.log("登记关键原料留样", b.getBatchNo(), s.getSampleNo() + "，" + item.getName() + " " + plain(s.getQty()) + " " + item.getUnit() + "，从 " + w.getName()
                + " 扣减，存于 " + s.getLocation() + "，保存至 " + until);
        return check(b);
    }

    private LocalDate until(Batch b, KeyMaterial k, LocalDate asked) {
        LocalDate min = KeyMaterialRule.minUntil(b.getExpDate(), k.getKeepMonths());
        if (min == null && asked == null) {
            throw new BizException("批次 " + b.getBatchNo() + " 没有有效期，请填写留样保存到哪天");
        }
        if (asked == null) {
            return min;
        }
        if (min != null && asked.isBefore(min)) {
            throw new BizException("目录要求有效期满后再保存 " + k.getKeepMonths() + " 个月，留样至少保存到 " + min);
        }
        if (asked.isBefore(time.today())) {
            throw new BizException("保存期限不能早于今天");
        }
        return asked;
    }

    @LocksFirst
    @Transactional
    public SampleView use(Long batchId, Long id, UseReq req) {
        Batch b = lockBatch(batchId);
        RawSample s = held(batchId, id);
        Item item = lookup.item(b.getItemId());
        if (req.qty().compareTo(s.getRemainingQty()) > 0) {
            throw new BizException("留样只剩 " + plain(s.getRemainingQty()) + " " + item.getUnit());
        }
        s.setRemainingQty(s.getRemainingQty().subtract(req.qty()));
        if (s.getRemainingQty().signum() == 0) {
            s.setStatus(RetainStatus.USED_UP);
        }
        samples.save(s);
        record(s, RetainTxnType.USE, req.qty(), req.reason(), currentUser.usernameOrSystem());
        audit.log("领用关键原料留样", b.getBatchNo(), s.getSampleNo() + " 领用 " + plain(req.qty()) + " " + item.getUnit() + "，剩余 " + plain(s.getRemainingQty()), req.reason().trim());
        return views(List.of(s)).get(0);
    }

    @LocksFirst
    @Transactional
    public SampleView destroy(Long batchId, Long id, DestroyReq req) {
        Batch b = lockBatch(batchId);
        RawSample s = held(batchId, id);
        AppUser signer = signature.verify(req.password());
        if (!s.getRetainUntil().isBefore(time.today())) {
            throw new BizException("留样要保存到 " + s.getRetainUntil() + "，保存期满后才能销毁");
        }
        BigDecimal qty = s.getRemainingQty();
        s.setRemainingQty(BigDecimal.ZERO);
        s.setStatus(RetainStatus.DESTROYED);
        samples.save(s);
        record(s, RetainTxnType.DESTROY, qty, req.reason(), signer.getDisplayName());
        audit.log("销毁关键原料留样", b.getBatchNo(), s.getSampleNo() + " " + plain(qty) + " " + lookup.item(b.getItemId()).getUnit() + "，签批人 " + signer.getDisplayName(), req.reason().trim());
        return views(List.of(s)).get(0);
    }

    /** 登记错了的作废，数量退回原来的仓。领用过的不能作废。 */
    @LocksFirst
    @Transactional
    public SampleView voidSample(Long batchId, Long id, VoidReq req) {
        Batch b = lockBatch(batchId);
        RawSample s = held(batchId, id);
        if (s.getRemainingQty().compareTo(s.getQty()) != 0) {
            throw new BizException(s.getSampleNo() + " 已经领用过，不能作废");
        }
        s.setDupKey(null);
        s.setVoidedBy(currentUser.usernameOrSystem());
        s.setVoidedAt(time.now());
        s.setVoidReason(req.reason().trim());
        samples.save(s);
        inventory.change(b, s.getWarehouseId(), s.getQty(), TxnType.RETAIN, b.getBatchNo());
        audit.log("作废关键原料留样", b.getBatchNo(), s.getSampleNo() + "，" + plain(s.getQty()) + " " + lookup.item(b.getItemId()).getUnit() + " 退回 "
                + lookup.warehouse(s.getWarehouseId()).getName(), s.getVoidReason());
        return views(List.of(s)).get(0);
    }

    // ---------- 内部 ----------

    private Batch lockBatch(Long batchId) {
        return batches.lockById(batchId).orElseThrow(() -> BizException.notFound("批次"));
    }

    private RawSample held(Long batchId, Long id) {
        RawSample s = samples.lockByIdAndBatchId(id, batchId).orElseThrow(() -> BizException.notFound("原料留样"));
        if (s.getDupKey() == null) {
            throw new BizException(s.getSampleNo() + " 已经作废");
        }
        if (s.getStatus() != RetainStatus.HELD) {
            throw new BizException(s.getSampleNo() + " 当前为" + s.getStatus().getLabel());
        }
        return s;
    }

    private void record(RawSample s, RetainTxnType type, BigDecimal qty, String reason, String by) {
        RawSampleTxn t = new RawSampleTxn();
        t.setSampleId(s.getId());
        t.setTxnType(type);
        t.setQty(qty);
        t.setReason(reason.trim());
        t.setDoneBy(by);
        t.setDoneAt(time.now());
        txns.save(t);
    }

    private List<SampleView> views(Collection<RawSample> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(RawSample::getBatchId).collect(Collectors.toSet())).stream().collect(Collectors.toMap(Batch::getId, b -> b));
        Map<Long, List<RawSampleTxn>> tm = txns.findBySampleIdInOrderById(list.stream().map(RawSample::getId).toList()).stream().collect(Collectors.groupingBy(RawSampleTxn::getSampleId));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        LocalDate today = time.today();
        return list.stream().map(s -> {
            Batch b = bm.get(s.getBatchId());
            Item i = im.get(b.getItemId());
            Partner p = b.getPartnerId() == null ? null : pm.get(b.getPartnerId());
            boolean voided = s.getDupKey() == null;
            return new SampleView(s.getId(), s.getSampleNo(), b.getId(), b.getBatchNo(), b.getExtBatchNo(), i.getCode(), i.getName(), i.getUnit(),
                    p == null ? null : p.getName(), s.getMakerName(), s.getSpec(), s.getStorageReq(), b.getMfgDate(), b.getExpDate(), s.getQty(), s.getRemainingQty(),
                    wm.get(s.getWarehouseId()).getName(), s.getLocation(), s.getRetainUntil(), !voided && s.getStatus() == RetainStatus.HELD && s.getRetainUntil().isBefore(today),
                    s.getStatus(), voided ? "已作废" : s.getStatus().getLabel(), s.getCreatedBy(), s.getCreatedAt(), voided, s.getVoidReason(), s.getVoidedBy(), s.getVoidedAt(),
                    tm.getOrDefault(s.getId(), List.of()).stream().map(t -> new TxnView(t.getId(), t.getTxnType().getLabel(), t.getQty(), t.getReason(), t.getDoneBy(), t.getDoneAt())).toList());
        }).toList();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
