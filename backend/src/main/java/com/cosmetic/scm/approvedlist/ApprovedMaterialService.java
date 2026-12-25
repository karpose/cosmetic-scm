package com.cosmetic.scm.approvedlist;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ApprovedMaterialStatus;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.RawMaterialStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule.State;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.master.RawMaterialProfileRepository;
import com.cosmetic.scm.purchase.PoLine;
import com.cosmetic.scm.purchase.PoLineRepository;
import com.cosmetic.scm.purchase.PurchaseOrder;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.qms.SupplierAudit;
import com.cosmetic.scm.qms.SupplierAuditRepository;
import com.cosmetic.scm.quality.QualitySpec;
import com.cosmetic.scm.quality.QualitySpecRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.FormulaAccess;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 合格物料供应商名录：哪家供应商可以供哪种物料、由哪家企业生产（GMP 第二十八条第二款）。
 * 采购或质量登记，质量安全负责人签批；内容变了重新登记，签批后替换同一来源的旧记录。写操作第一句锁供应商，同一家的登记、签批、移出串行。
 */
@Service
@RequiredArgsConstructor
public class ApprovedMaterialService {

    /** 买过但没列入名录的，往前看几个月的采购单。 */
    static final int GAP_MONTHS = 12;
    private static final List<PoStatus> OPEN = List.of(PoStatus.OPEN, PoStatus.PARTIAL);

    private final ApprovedMaterialRepository entries;
    private final ApprovedSources sources;
    private final PartnerRepository partners;
    private final ItemRepository items;
    private final MasterLookup lookup;
    private final SupplierAuditRepository audits;
    private final QualitySpecRepository specs;
    private final RawMaterialProfileRepository rawProfiles;
    private final PurchaseOrderRepository orders;
    private final PoLineRepository poLines;
    private final BatchRepository batches;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record RegisterReq(@NotNull(message = "请选择物料") Long itemId,
                              @NotBlank(message = "请填写生产企业名称") @Size(max = 100, message = "生产企业名称最多 100 字") String makerName,
                              @Size(max = 200, message = "生产企业地址最多 200 字") String makerAddress,
                              @NotBlank(message = "请填写质量要求") @Size(max = 500, message = "质量要求最多 500 字") String qualityReq,
                              @NotBlank(message = "请写明审核评价的依据") @Size(max = 500, message = "评价依据最多 500 字") String basis) {
    }

    public record EntryRef(@NotNull Long supplierId, @NotNull Long id) {
    }

    public record ApproveReq(@NotEmpty(message = "请选择要签批的名录") @Size(max = 500, message = "一次最多签批 500 条") List<@NotNull @Valid EntryRef> entries,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    public record RejectReq(@NotBlank(message = "请写明退回原因") @Size(max = 300) String note) {
    }

    public record RetireReq(@NotBlank(message = "请写明移出原因") @Size(max = 300) String reason, @NotBlank(message = "请输入签批密码") String password) {
    }

    public record MakerReq(@NotBlank(message = "请填写生产企业名称") @Size(max = 100, message = "生产企业名称最多 100 字") String makerName) {
    }

    /** usable：在名录内，而且供应商现在能下单。rawProfile：原料资料里有没有这家生产商签批过的资料，包材和看不到配方信息的岗位为空。 */
    public record EntryView(Long id, String entryNo, Long supplierId, String supplierCode, String supplierName, String supplierAddress, String supplierContact,
                            boolean supplierCritical, boolean supplierUsable, LocalDate lastAuditDate, String lastAuditResult,
                            Long itemId, String itemCode, String itemName, ItemType itemType, String makerName, String makerAddress, String qualityReq, String basis,
                            ApprovedMaterialStatus status, String statusLabel, boolean usable, Boolean rawProfile,
                            String createdBy, LocalDateTime createdAt, String signedBy, LocalDateTime signedAt, String rejectNote,
                            String retireReason, String retiredBy, LocalDateTime retiredAt) {
    }

    /** 近一年买过、或有没收齐的采购单，但没有列入名录。makers：原料资料里签批过的生产商，登记时可以直接选。 */
    public record GapRow(Long supplierId, String supplierName, Long itemId, String itemCode, String itemName, State state, String stateLabel,
                         LocalDate lastOrderDate, long openPos, List<String> makers) {
    }

    /** required：采购规则里，没列入名录的来源不能下单和放行。 */
    public record Overview(boolean required, int listed, int pending, List<EntryView> rows, List<GapRow> gaps) {
    }

    /** blocked：按现在的规则不能下单。 */
    public record CheckView(Long supplierId, Long itemId, State state, String stateLabel, String text, boolean blocked, List<String> makers) {
    }

    /** 待检的采购批次和名录的核对结果。text 为空表示在名录内；blocked：按现在的规则不能放行。 */
    public record BatchSourceView(Long batchId, String batchNo, String supplierName, String itemName, String makerName, State state, String stateLabel,
                                  String text, boolean blocked, List<String> makers) {
    }

    /** openPoNos：移出以后还没收齐的采购单。 */
    public record RetireResult(EntryView entry, List<String> openPoNos) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public Overview overview() {
        List<EntryView> rows = views(entries.findAllByOrderByIdDesc());
        return new Overview(sources.required(), (int) rows.stream().filter(r -> r.status() == ApprovedMaterialStatus.APPROVED).count(),
                (int) rows.stream().filter(r -> r.status() == ApprovedMaterialStatus.PENDING).count(), rows, gaps());
    }

    @Transactional(readOnly = true)
    public List<EntryView> exportRows() {
        return views(entries.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<GapRow> gaps() {
        List<Object[]> found = entries.boughtButNotListed(time.today().minusMonths(GAP_MONTHS), OPEN, PoStatus.CANCELLED, ApprovedMaterialStatus.APPROVED);
        if (found.isEmpty()) {
            return List.of();
        }
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Item> im = lookup.itemMap();
        ApprovedSources.Checker checker = sources.ofSuppliers(found.stream().map(r -> (Long) r[0]).collect(Collectors.toSet()));
        Map<Long, List<String>> known = rawMakers(found.stream().map(r -> (Long) r[1]).collect(Collectors.toSet()));
        return found.stream().map(r -> {
            Item i = im.get((Long) r[1]);
            State s = checker.order((Long) r[0], i.getId(), null);
            return new GapRow((Long) r[0], pm.get((Long) r[0]).getName(), i.getId(), i.getCode(), i.getName(), s, s.getLabel(), (LocalDate) r[2],
                    ((Number) r[3]).longValue(), known.getOrDefault(i.getId(), List.of()));
        }).sorted(Comparator.comparing(GapRow::supplierName).thenComparing(GapRow::itemCode)).toList();
    }

    /** 下单、收货、询价前核对几家供应商的几种物料。 */
    @Transactional(readOnly = true)
    public List<CheckView> check(Collection<Long> supplierIds, Collection<Long> itemIds) {
        if (supplierIds.isEmpty() || itemIds.isEmpty()) {
            return List.of();
        }
        boolean required = sources.required();
        ApprovedSources.Checker checker = sources.ofSuppliers(supplierIds);
        Map<Long, Partner> pm = partners.findAllById(supplierIds).stream().collect(Collectors.toMap(Partner::getId, p -> p));
        Map<Long, Item> im = items.findAllById(itemIds).stream().collect(Collectors.toMap(Item::getId, i -> i));
        List<CheckView> out = new ArrayList<>();
        for (Long sid : new TreeSet<>(pm.keySet())) {
            for (Long iid : new TreeSet<>(im.keySet())) {
                State s = checker.order(sid, iid, null);
                out.add(new CheckView(sid, iid, s, s.getLabel(), checker.text(s, pm.get(sid).getName(), im.get(iid).getName(), sid, iid, null),
                        ApprovedSourceRule.blocksOrder(s, required), checker.makers(sid, iid)));
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<BatchSourceView> quarantine() {
        List<Batch> list = batches.findByStatusInOrderByIdDesc(List.of(BatchStatus.QUARANTINE)).stream()
                .filter(b -> b.getSourceType() == SourceType.PO && b.getPartnerId() != null).toList();
        if (list.isEmpty()) {
            return List.of();
        }
        boolean required = sources.required();
        ApprovedSources.Checker checker = sources.ofSuppliers(list.stream().map(Batch::getPartnerId).collect(Collectors.toSet()));
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Item> im = lookup.itemMap();
        return list.stream().map(b -> batchView(b, checker, required, pm.get(b.getPartnerId()), im.get(b.getItemId()))).toList();
    }

    private static BatchSourceView batchView(Batch b, ApprovedSources.Checker checker, boolean required, Partner supplier, Item item) {
        State s = checker.batch(supplier.getId(), item.getId(), b.getMakerName());
        return new BatchSourceView(b.getId(), b.getBatchNo(), supplier.getName(), item.getName(), b.getMakerName(), s, s.getLabel(),
                checker.text(s, supplier.getName(), item.getName(), supplier.getId(), item.getId(), b.getMakerName()),
                ApprovedSourceRule.blocksRelease(s, required), checker.makers(supplier.getId(), item.getId()));
    }

    // ---------- 登记和签批 ----------

    @LocksFirst
    @Transactional
    public EntryView register(Long supplierId, RegisterReq req) {
        Partner supplier = lockSupplier(supplierId);
        Item item = lookup.item(req.itemId());
        String error = notListable(supplier, item);
        if (error != null) {
            throw new BizException(error);
        }
        if (entries.findBySupplierIdInOrderById(List.of(supplierId)).stream().anyMatch(a -> a.getStatus() == ApprovedMaterialStatus.PENDING
                && sameSource(a, item.getId(), req.makerName()))) {
            throw new BizException(supplier.getName() + " 供应的 " + item.getName() + "（生产企业 " + req.makerName().trim() + "）已有一条待签批，请先签批或退回");
        }
        ApprovedMaterial a = entries.save(pending(supplierId, req, docNo.next("AML", time.today()), currentUser.usernameOrSystem(), time.now()));
        audit.log("登记合格物料供应商", a.getEntryNo(), describe(a, supplier, item), a.getBasis());
        return view(a);
    }

    static ApprovedMaterial pending(Long supplierId, RegisterReq req, String entryNo, String by, LocalDateTime now) {
        ApprovedMaterial a = new ApprovedMaterial();
        a.setEntryNo(entryNo);
        a.setSupplierId(supplierId);
        a.setItemId(req.itemId());
        a.setMakerName(req.makerName().trim());
        a.setMakerAddress(req.makerAddress() == null || req.makerAddress().isBlank() ? null : req.makerAddress().trim());
        a.setQualityReq(req.qualityReq().trim());
        a.setBasis(req.basis().trim());
        a.setStatus(ApprovedMaterialStatus.PENDING);
        a.setCreatedBy(by);
        a.setCreatedAt(now);
        return a;
    }

    /** 不能列入名录的原因，可以的返回 null。登记和导入共用。 */
    static String notListable(Partner supplier, Item item) {
        if (supplier.getKind() != PartnerKind.SUPPLIER) {
            return supplier.getName() + " 不是物料供应商";
        }
        if (item.getItemType() == ItemType.FG || item.getItemType() == ItemType.SF) {
            return item.getName() + " 是" + item.getItemType().getLabel() + "，名录只登记原料和包材";
        }
        return item.isActive() ? null : item.getName() + " 已停用";
    }

    /** 可以一次签批多条，有一条不行就都不生效。同一来源的旧记录随签批移出。 */
    @LocksFirst
    @Transactional
    public List<EntryView> approve(ApproveReq req) {
        Map<Long, Partner> suppliers = partners.lockByIds(req.entries().stream().map(EntryRef::supplierId).collect(Collectors.toCollection(TreeSet::new)))
                .stream().collect(Collectors.toMap(Partner::getId, p -> p));
        AppUser signer = signature.verify(req.password());
        Map<Long, List<ApprovedMaterial>> bySupplier = entries.findBySupplierIdInOrderById(suppliers.keySet()).stream()
                .collect(Collectors.groupingBy(ApprovedMaterial::getSupplierId));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Long> lastAudit = audits.findLatestPerPartner().stream().collect(Collectors.toMap(SupplierAudit::getPartnerId, SupplierAudit::getId));
        LocalDate today = time.today();
        LocalDateTime now = time.now();
        List<ApprovedMaterial> done = new ArrayList<>();
        for (EntryRef ref : req.entries().stream().distinct().toList()) {
            List<ApprovedMaterial> mine = bySupplier.getOrDefault(ref.supplierId(), List.of());
            ApprovedMaterial a = require(mine, ref.id(), ApprovedMaterialStatus.PENDING, "签批");
            Partner supplier = suppliers.get(ref.supplierId());
            Item item = im.get(a.getItemId());
            if (signer.getUsername().equals(a.getCreatedBy())) {
                throw new BizException(a.getEntryNo() + " 是你登记的，签批人不能是登记人");
            }
            if (!supplier.isQualified()) {
                throw new BizException(supplier.getName() + " 还没有审核合格，不能列入名录。请先登记供应商审核");
            }
            if (supplier.licenseExpired(today)) {
                throw new BizException(supplier.getName() + " 的资质已于 " + supplier.getLicenseExpiry() + " 过期，请先更新主数据里的资质");
            }
            if (item.isBanned() || !item.isActive()) {
                throw new BizException(item.getName() + (item.isBanned() ? " 是禁用原料" : " 已停用") + "，不能列入名录");
            }
            List<String> replaced = new ArrayList<>();
            for (ApprovedMaterial old : mine) {
                if (old.getStatus() == ApprovedMaterialStatus.APPROVED && sameSource(old, a.getItemId(), a.getMakerName())) {
                    retire(old, "由 " + a.getEntryNo() + " 替代", signer, now);
                    replaced.add(old.getEntryNo());
                }
            }
            a.setStatus(ApprovedMaterialStatus.APPROVED);
            a.setSignedBy(signer.getUsername());
            a.setSignedAt(now);
            a.setAuditId(lastAudit.get(supplier.getId()));
            entries.save(a);
            done.add(a);
            audit.log("签批合格物料供应商", a.getEntryNo(), describe(a, supplier, item) + (replaced.isEmpty() ? "" : "；替代 " + String.join("、", replaced))
                    + "，签批人 " + signer.getDisplayName(), a.getBasis());
        }
        return views(done);
    }

    @LocksFirst
    @Transactional
    public EntryView reject(Long supplierId, Long id, RejectReq req) {
        Partner supplier = lockSupplier(supplierId);
        ApprovedMaterial a = require(entries.findBySupplierIdInOrderById(List.of(supplierId)), id, ApprovedMaterialStatus.PENDING, "退回");
        a.setStatus(ApprovedMaterialStatus.REJECTED);
        a.setRejectNote(req.note().trim());
        entries.save(a);
        audit.log("退回合格物料供应商", a.getEntryNo(), describe(a, supplier, lookup.item(a.getItemId())), a.getRejectNote());
        return view(a);
    }

    /** 移出以后这个来源不能再下单。已经下的采购单不自动取消，收货时提醒。 */
    @LocksFirst
    @Transactional
    public RetireResult retire(Long supplierId, Long id, RetireReq req) {
        Partner supplier = lockSupplier(supplierId);
        ApprovedMaterial a = require(entries.findBySupplierIdInOrderById(List.of(supplierId)), id, ApprovedMaterialStatus.APPROVED, "移出");
        AppUser signer = signature.verify(req.password());
        retire(a, req.reason().trim(), signer, time.now());
        List<String> openPos = openPos(a);
        audit.log("移出合格物料供应商", a.getEntryNo(), describe(a, supplier, lookup.item(a.getItemId()))
                + (openPos.isEmpty() ? "" : "；没收齐的采购单 " + openPos.size() + " 张") + "，签批人 " + signer.getDisplayName(), a.getRetireReason());
        return new RetireResult(view(a), openPos);
    }

    private void retire(ApprovedMaterial a, String reason, AppUser by, LocalDateTime now) {
        a.setStatus(ApprovedMaterialStatus.RETIRED);
        a.setRetireReason(reason);
        a.setRetiredBy(by.getUsername());
        a.setRetiredAt(now);
        entries.save(a);
    }

    /** 这家供应商这种物料还没收齐的采购单；写明了别家生产企业的不算。 */
    private List<String> openPos(ApprovedMaterial a) {
        Map<Long, String> open = orders.findBySupplierIdAndStatusInOrderById(a.getSupplierId(), OPEN).stream()
                .collect(Collectors.toMap(PurchaseOrder::getId, PurchaseOrder::getPoNo));
        if (open.isEmpty()) {
            return List.of();
        }
        String key = ApprovedSourceRule.makerKey(a.getMakerName());
        return poLines.findByPoIdIn(open.keySet()).stream()
                .filter(l -> l.getItemId().equals(a.getItemId()) && l.remaining().signum() > 0
                        && (l.getMakerName() == null || ApprovedSourceRule.makerKey(l.getMakerName()).equals(key)))
                .map(PoLine::getPoId).distinct().sorted().map(open::get).toList();
    }

    /** 收货时没登记或登记错了生产企业的，放行前由仓库或质量部门按包装标签补登。 */
    @LocksFirst
    @Transactional
    public BatchSourceView recordMaker(Long batchId, MakerReq req) {
        Batch b = batches.lockById(batchId).orElseThrow(() -> BizException.notFound("批次"));
        if (b.getSourceType() != SourceType.PO || b.getPartnerId() == null) {
            throw new BizException("批次 " + b.getBatchNo() + " 不是采购收货的批次，不用登记生产企业");
        }
        if (b.getStatus() != BatchStatus.QUARANTINE) {
            throw new BizException("批次 " + b.getBatchNo() + " 当前为" + b.getStatus().getLabel() + "，只有待检的批次能登记生产企业");
        }
        ApprovedSources.Checker checker = sources.ofSuppliers(List.of(b.getPartnerId()));
        String before = b.getMakerName();
        b.setMakerName(checker.makerFor(b.getPartnerId(), b.getItemId(), req.makerName()));
        batches.save(b);
        Item item = lookup.item(b.getItemId());
        audit.log("登记物料生产企业", b.getBatchNo(), item.getName() + "，" + (before == null ? "" : before + " → ") + b.getMakerName());
        return batchView(b, checker, sources.required(), lookup.partner(b.getPartnerId()), item);
    }

    // ---------- 内部 ----------

    private Partner lockSupplier(Long supplierId) {
        return partners.lockById(supplierId).orElseThrow(() -> BizException.notFound("供应商"));
    }

    static boolean sameSource(ApprovedMaterial a, Long itemId, String maker) {
        return a.getItemId().equals(itemId) && ApprovedSourceRule.makerKey(a.getMakerName()).equals(ApprovedSourceRule.makerKey(maker));
    }

    private static ApprovedMaterial require(List<ApprovedMaterial> mine, Long id, ApprovedMaterialStatus need, String action) {
        ApprovedMaterial a = mine.stream().filter(x -> x.getId().equals(id)).findFirst().orElseThrow(() -> BizException.notFound("名录记录"));
        if (a.getStatus() != need) {
            throw new BizException(a.getEntryNo() + " 当前为" + a.getStatus().getLabel() + "，不能" + action);
        }
        return a;
    }

    private static String describe(ApprovedMaterial a, Partner supplier, Item item) {
        return supplier.getName() + " 供应 " + item.getCode() + " " + item.getName() + "，生产企业 " + a.getMakerName() + "，质量要求：" + a.getQualityReq();
    }

    /** 原料资料里签批过的生产商，按物料。看不到配方信息的岗位拿不到。 */
    private Map<Long, List<String>> rawMakers(Set<Long> itemIds) {
        if (itemIds.isEmpty() || FormulaAccess.hidden()) {
            return Map.of();
        }
        Map<Long, List<String>> out = new HashMap<>();
        rawProfiles.findByItemIdInAndStatusOrderById(itemIds, RawMaterialStatus.APPROVED)
                .forEach(p -> out.computeIfAbsent(p.getItemId(), k -> new ArrayList<>()).add(p.getMakerName()));
        out.replaceAll((k, v) -> v.stream().distinct().toList());
        return out;
    }

    private EntryView view(ApprovedMaterial a) {
        return views(List.of(a)).get(0);
    }

    private List<EntryView> views(List<ApprovedMaterial> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, SupplierAudit> last = audits.findLatestPerPartner().stream().collect(Collectors.toMap(SupplierAudit::getPartnerId, x -> x));
        boolean hidden = FormulaAccess.hidden();
        Map<Long, List<String>> raw = rawMakers(list.stream().map(ApprovedMaterial::getItemId).collect(Collectors.toSet()));
        LocalDate today = time.today();
        return list.stream().map(a -> {
            Partner s = pm.get(a.getSupplierId());
            Item i = im.get(a.getItemId());
            SupplierAudit la = last.get(s.getId());
            Boolean profile = hidden || i.getItemType() != ItemType.RM ? null : raw.getOrDefault(i.getId(), List.of()).stream()
                    .anyMatch(m -> ApprovedSourceRule.makerKey(m).equals(ApprovedSourceRule.makerKey(a.getMakerName())));
            return new EntryView(a.getId(), a.getEntryNo(), s.getId(), s.getCode(), s.getName(), s.getAddress(), s.getContact(), s.isCriticalSupplier(),
                    s.usable(today), la == null ? null : la.getAuditDate(), la == null ? null : la.getResult().getLabel(),
                    i.getId(), i.getCode(), i.getName(), i.getItemType(), a.getMakerName(), a.getMakerAddress(), a.getQualityReq(), a.getBasis(),
                    a.getStatus(), a.getStatus().getLabel(), a.getStatus() == ApprovedMaterialStatus.APPROVED && s.usable(today), profile,
                    a.getCreatedBy(), a.getCreatedAt(), a.getSignedBy(), a.getSignedAt(), a.getRejectNote(), a.getRetireReason(), a.getRetiredBy(), a.getRetiredAt());
        }).toList();
    }

    /** 登记时带出的默认值：现行质量标准的编号，以及原料资料里的生产商。 */
    public record PrefillView(String qualityReq, List<String> makers) {
    }

    @Transactional(readOnly = true)
    public PrefillView prefill(Long itemId) {
        String req = specs.findFirstByItemIdAndStatus(itemId, SpecStatus.EFFECTIVE).map(ApprovedMaterialService::specText).orElse(null);
        return new PrefillView(req, rawMakers(Set.of(itemId)).getOrDefault(itemId, List.of()));
    }

    private static String specText(QualitySpec s) {
        return "符合本公司质量标准 " + s.getSpecNo() + " 第 " + s.getVersionNo() + " 版";
    }
}
