package com.cosmetic.scm.keymaterial;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.cosmetic.scm.approvedlist.ApprovedMaterial;
import com.cosmetic.scm.approvedlist.ApprovedMaterialRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ApprovedMaterialStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.KeyMaterialStatus;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.qms.SupplierAudit;
import com.cosmetic.scm.qms.SupplierAuditRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 关键原料目录（GMP 第三十条第二款、第二十八条第二款）。哪些是关键原料由质量部定，系统不预置、不判断。
 * 质量部门登记，质量安全负责人签批；内容变了重新登记，签批后替换旧的。写操作第一句锁物料，同一种原料的登记、签批、移出串行。
 */
@Service
@RequiredArgsConstructor
public class KeyMaterialService {

    private final KeyMaterialRepository entries;
    private final KeyMaterials checks;
    private final ItemRepository items;
    private final MasterLookup lookup;
    private final ApprovedMaterialRepository approved;
    private final SupplierAuditRepository audits;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record RegisterReq(@NotBlank(message = "请写明为什么列为关键原料") @Size(max = 500, message = "认定理由最多 500 字") String reason,
                              @NotBlank(message = "请填写原料规格，留样标签上要印") @Size(max = 200, message = "原料规格最多 200 字") String spec,
                              @NotBlank(message = "请填写贮存条件，留样标签上要印") @Size(max = 200, message = "贮存条件最多 200 字") String storageReq,
                              @NotNull(message = "请填写每批留样数量") @Positive(message = "每批留样数量要大于 0") @Qty BigDecimal minQty,
                              @NotBlank(message = "请写明留样数量是怎么定的") @Size(max = 300, message = "数量依据最多 300 字") String qtyBasis,
                              @NotNull(message = "请填写有效期满后再保存几个月") @Min(value = 0, message = "保存月数不能为负") @Max(value = 120, message = "保存月数最多 120") Integer keepMonths) {
    }

    public record EntryRef(@NotNull Long itemId, @NotNull Long id) {
    }

    public record ApproveReq(@NotEmpty(message = "请选择要签批的记录") @Size(max = 200, message = "一次最多签批 200 条") List<@NotNull @Valid EntryRef> entries,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    public record RejectReq(@NotBlank(message = "请写明退回原因") @Size(max = 300) String note) {
    }

    public record RetireReq(@NotBlank(message = "请写明移出原因") @Size(max = 300) String reason, @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 名录里供这种原料的供应商。critical：主数据里标了关键原料供应商。 */
    public record SupplierRow(Long id, String name, List<String> makers, boolean critical, LocalDate lastAuditDate, String lastAuditResult) {
    }

    public record EntryView(Long id, String entryNo, Long itemId, String itemCode, String itemName, String unit, String reason, String spec, String storageReq,
                            BigDecimal minQty, String qtyBasis, int keepMonths, KeyMaterialStatus status, String statusLabel, LocalDateTime effectiveFrom,
                            List<SupplierRow> suppliers, String createdBy, LocalDateTime createdAt, String signedBy, LocalDateTime signedAt, String rejectNote,
                            String retireReason, String retiredBy, LocalDateTime retiredAt) {
    }

    /** required：采购规则里，关键原料没有留样的不能检验放行。 */
    public record Overview(boolean required, int listed, int pending, List<EntryView> rows) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        List<EntryView> rows = views(entries.findAllByOrderByIdDesc());
        return new Overview(checks.required(), (int) rows.stream().filter(r -> r.status() == KeyMaterialStatus.APPROVED).count(),
                (int) rows.stream().filter(r -> r.status() == KeyMaterialStatus.PENDING).count(), rows);
    }

    @Transactional(readOnly = true)
    public List<EntryView> exportRows() {
        return views(entries.findAllByOrderByIdDesc());
    }

    @LocksFirst
    @Transactional
    public EntryView register(Long itemId, RegisterReq req) {
        Item item = lockItem(itemId);
        if (item.getItemType() != ItemType.RM) {
            throw new BizException(item.getName() + " 不是原料，关键原料目录只登记原料");
        }
        if (!item.isActive()) {
            throw new BizException(item.getName() + " 已停用");
        }
        if (find(entries.findByItemIdOrderById(itemId), KeyMaterialStatus.PENDING) != null) {
            throw new BizException(item.getName() + " 已有一条待签批，请先签批或退回");
        }
        KeyMaterial k = new KeyMaterial();
        k.setEntryNo(docNo.next("KM", time.today()));
        k.setItemId(itemId);
        k.setReason(req.reason().trim());
        k.setSpec(req.spec().trim());
        k.setStorageReq(req.storageReq().trim());
        k.setMinQty(req.minQty());
        k.setQtyBasis(req.qtyBasis().trim());
        k.setKeepMonths(req.keepMonths());
        k.setStatus(KeyMaterialStatus.PENDING);
        k.setCreatedBy(currentUser.usernameOrSystem());
        k.setCreatedAt(time.now());
        entries.save(k);
        audit.log("登记关键原料", k.getEntryNo(), describe(k, item), k.getReason());
        return view(k);
    }

    /** 可以一次签批多条，有一条不行就都不生效。同一种原料的旧记录随签批移出。 */
    @LocksFirst
    @Transactional
    public List<EntryView> approve(ApproveReq req) {
        Map<Long, Item> locked = items.lockByIds(req.entries().stream().map(EntryRef::itemId).collect(Collectors.toCollection(TreeSet::new)))
                .stream().collect(Collectors.toMap(Item::getId, i -> i));
        AppUser signer = signature.verify(req.password());
        // 和批次收货时间比较，按整秒记
        LocalDateTime now = time.now().truncatedTo(ChronoUnit.SECONDS);
        Map<Long, List<KeyMaterial>> byItem = entries.findByItemIdInOrderById(locked.keySet()).stream().collect(Collectors.groupingBy(KeyMaterial::getItemId));
        List<KeyMaterial> done = new java.util.ArrayList<>();
        for (EntryRef ref : req.entries().stream().distinct().toList()) {
            List<KeyMaterial> mine = byItem.getOrDefault(ref.itemId(), List.of());
            KeyMaterial k = require(mine, ref.id(), KeyMaterialStatus.PENDING, "签批");
            Item item = locked.get(ref.itemId());
            if (signer.getUsername().equals(k.getCreatedBy())) {
                throw new BizException(k.getEntryNo() + " 是你登记的，签批人不能是登记人");
            }
            if (!item.isActive()) {
                throw new BizException(item.getName() + " 已停用，不能列入关键原料目录");
            }
            KeyMaterial old = find(mine, KeyMaterialStatus.APPROVED);
            k.setEffectiveFrom(now);
            if (old != null) {
                k.setEffectiveFrom(old.getEffectiveFrom());
                retire(old, "由 " + k.getEntryNo() + " 替代", signer, now);
            }
            k.setStatus(KeyMaterialStatus.APPROVED);
            k.setSignedBy(signer.getUsername());
            k.setSignedAt(now);
            entries.save(k);
            done.add(k);
            audit.log("签批关键原料", k.getEntryNo(), describe(k, item) + (old == null ? "" : "；替代 " + old.getEntryNo())
                    + "，签批人 " + signer.getDisplayName(), k.getReason());
        }
        return views(done);
    }

    @LocksFirst
    @Transactional
    public EntryView reject(Long itemId, Long id, RejectReq req) {
        Item item = lockItem(itemId);
        KeyMaterial k = require(entries.findByItemIdOrderById(itemId), id, KeyMaterialStatus.PENDING, "退回");
        k.setStatus(KeyMaterialStatus.REJECTED);
        k.setRejectNote(req.note().trim());
        entries.save(k);
        audit.log("退回关键原料", k.getEntryNo(), describe(k, item), k.getRejectNote());
        return view(k);
    }

    /** 移出以后收的批次不再要求留样，已经留的照旧保存到期。 */
    @LocksFirst
    @Transactional
    public EntryView retire(Long itemId, Long id, RetireReq req) {
        Item item = lockItem(itemId);
        KeyMaterial k = require(entries.findByItemIdOrderById(itemId), id, KeyMaterialStatus.APPROVED, "移出");
        AppUser signer = signature.verify(req.password());
        retire(k, req.reason().trim(), signer, time.now());
        audit.log("移出关键原料", k.getEntryNo(), describe(k, item) + "，签批人 " + signer.getDisplayName(), k.getRetireReason());
        return view(k);
    }

    // ---------- 内部 ----------

    private void retire(KeyMaterial k, String reason, AppUser by, LocalDateTime now) {
        k.setStatus(KeyMaterialStatus.RETIRED);
        k.setRetireReason(reason);
        k.setRetiredBy(by.getUsername());
        k.setRetiredAt(now);
        entries.save(k);
    }

    private Item lockItem(Long itemId) {
        return items.lockById(itemId).orElseThrow(() -> BizException.notFound("物料"));
    }

    private static KeyMaterial find(List<KeyMaterial> mine, KeyMaterialStatus status) {
        return mine.stream().filter(k -> k.getStatus() == status).findFirst().orElse(null);
    }

    private static KeyMaterial require(List<KeyMaterial> mine, Long id, KeyMaterialStatus need, String action) {
        KeyMaterial k = mine.stream().filter(x -> x.getId().equals(id)).findFirst().orElseThrow(() -> BizException.notFound("关键原料记录"));
        if (k.getStatus() != need) {
            throw new BizException(k.getEntryNo() + " 当前为" + k.getStatus().getLabel() + "，不能" + action);
        }
        return k;
    }

    private static String describe(KeyMaterial k, Item item) {
        return item.getCode() + " " + item.getName() + "，规格 " + k.getSpec() + "，每批留样不少于 " + k.getMinQty().stripTrailingZeros().toPlainString()
                + " " + item.getUnit() + "，有效期满后再保存 " + k.getKeepMonths() + " 个月，贮存条件：" + k.getStorageReq();
    }

    private EntryView view(KeyMaterial k) {
        return views(List.of(k)).get(0);
    }

    private List<EntryView> views(Collection<KeyMaterial> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, List<SupplierRow>> sm = suppliers(list.stream().map(KeyMaterial::getItemId).collect(Collectors.toSet()));
        return list.stream().map(k -> {
            Item i = im.get(k.getItemId());
            return new EntryView(k.getId(), k.getEntryNo(), i.getId(), i.getCode(), i.getName(), i.getUnit(), k.getReason(), k.getSpec(), k.getStorageReq(),
                    k.getMinQty(), k.getQtyBasis(), k.getKeepMonths(), k.getStatus(), k.getStatus().getLabel(), k.getEffectiveFrom(),
                    sm.getOrDefault(i.getId(), List.of()), k.getCreatedBy(), k.getCreatedAt(), k.getSignedBy(), k.getSignedAt(), k.getRejectNote(),
                    k.getRetireReason(), k.getRetiredBy(), k.getRetiredAt());
        }).toList();
    }

    /** 合格物料供应商名录里，供这些原料的供应商和生产企业。 */
    private Map<Long, List<SupplierRow>> suppliers(Collection<Long> itemIds) {
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, SupplierAudit> last = audits.findLatestPerPartner().stream().collect(Collectors.toMap(SupplierAudit::getPartnerId, a -> a));
        return approved.findByItemIdInOrderById(itemIds).stream().filter(a -> a.getStatus() == ApprovedMaterialStatus.APPROVED)
                .collect(Collectors.groupingBy(ApprovedMaterial::getItemId, Collectors.collectingAndThen(Collectors.toList(), rows ->
                        rows.stream().collect(Collectors.groupingBy(ApprovedMaterial::getSupplierId)).entrySet().stream().map(e -> {
                            Partner p = pm.get(e.getKey());
                            SupplierAudit a = last.get(p.getId());
                            return new SupplierRow(p.getId(), p.getName(), e.getValue().stream().map(ApprovedMaterial::getMakerName).distinct().toList(),
                                    p.isCriticalSupplier(), a == null ? null : a.getAuditDate(), a == null ? null : a.getResult().getLabel());
                        }).sorted(Comparator.comparing(SupplierRow::name)).toList())));
    }
}
