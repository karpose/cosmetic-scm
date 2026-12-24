package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.RawMaterialKind;
import com.cosmetic.scm.domain.RawMaterialStatus;
import com.cosmetic.scm.domain.rules.CasNumber;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.RawMaterialComponent;
import com.cosmetic.scm.master.RawMaterialComponentRepository;
import com.cosmetic.scm.master.RawMaterialCompositions;
import com.cosmetic.scm.master.RawMaterialProfile;
import com.cosmetic.scm.master.RawMaterialProfileRepository;
import com.cosmetic.scm.master.RegulatoryService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 原料资料：每种原料按生产商和质量规格登记组成，附上原料安全信息文件，质量安全负责人签批后使用。
 * 依据《化妆品注册备案资料管理规定》第二十九、四十二条和国家药监局 2026 年第 70 号公告第三条。
 * 签批后的组成参与配方校验（{@link RegulatoryService#materialRules}）。写操作都先锁物料行，同一原料的登记、签批、停用串行。
 */
@Service
@RequiredArgsConstructor
public class RawMaterialService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** 组分含量合计和 100% 的允许差，只容纳四舍五入。 */
    private static final BigDecimal SUM_TOLERANCE = new BigDecimal("0.1");

    private final RawMaterialProfileRepository profiles;
    private final RawMaterialComponentRepository components;
    private final RawMaterialCompositions compositions;
    private final ItemRepository items;
    private final RawMaterialUsage usage;
    private final ProductFilingRepository filings;
    private final AttachmentRepository attachments;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record ComponentReq(@NotBlank(message = "请填写组分的中文名称") @Size(max = 200) String cnName,
                               @NotBlank(message = "请填写组分的 INCI 名称") @Size(max = 200) String inciName,
                               @Size(max = 40) String casNo,
                               @NotNull(message = "请填写组分的含量") @DecimalMin(value = "0", inclusive = false, message = "组分的含量要大于 0") @DecimalMax(value = "100", message = "组分的含量不能超过 100%") @Digits(integer = 3, fraction = 6, message = "组分的含量最多 6 位小数") BigDecimal pct,
                               @DecimalMax(value = "100", message = "含量上限不能超过 100%") @Digits(integer = 3, fraction = 6, message = "含量上限最多 6 位小数") BigDecimal maxPct) {
    }

    public record RegisterReq(@NotNull(message = "请选择原料类型") RawMaterialKind kind,
                              @NotBlank(message = "请填写原料生产商名称") @Size(max = 100) String makerName,
                              @Size(max = 100) String tradeName, @Size(max = 200) String grade, @Size(max = 100) String fileRef,
                              @Size(max = 500) String useLimits, @Size(max = 500) String note,
                              @Valid @Size(max = 100, message = "一种原料最多登记 100 个组分") List<@NotNull ComponentReq> components) {
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record NoteReq(@NotBlank(message = "请写明原因") @Size(max = 300) String note) {
    }

    public record RetireReq(@NotBlank(message = "请写明停用原因") @Size(max = 300) String reason, @NotBlank(message = "请输入签批密码") String password) {
    }

    public record FilingNoteReq(@NotBlank(message = "请写明怎么处理的") @Size(max = 500) String note) {
    }

    public record ComponentView(String cnName, String inciName, String casNo, BigDecimal pct, BigDecimal maxPct) {
    }

    public record ProfileView(Long id, String profileNo, Long itemId, String itemCode, String itemName, RawMaterialKind kind, String kindLabel,
                              String makerName, String tradeName, String grade, String fileRef, String useLimits, String note,
                              RawMaterialStatus status, String statusLabel, String createdBy, LocalDateTime createdAt, String signedBy, LocalDateTime signedAt,
                              String rejectNote, String retireReason, String retiredBy, LocalDateTime retiredAt,
                              String filingProducts, String filingNote, String filingBy, LocalDateTime filingAt, boolean filingPending,
                              List<ComponentView> components) {
    }

    /** state：OK 有使用中的资料；PENDING 待签批；MISSING 没有。usedBy：生效配方里用到它的成品编码。 */
    public record MaterialRow(Long itemId, String code, String name, String inci, String casNo, boolean active, List<String> usedBy, String state, List<ProfileView> profiles) {
    }

    public record Overview(int used, int missing, int pending, int filingPending, List<MaterialRow> rows) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        List<Item> raw = items.findByItemTypeOrderByCode(ItemType.RM);
        Map<Long, List<ProfileView>> byItem = views(profiles.findAllByOrderByIdDesc(), raw).stream().collect(Collectors.groupingBy(ProfileView::itemId));
        Map<Long, Set<String>> usedBy = usage.byMaterial();
        List<MaterialRow> rows = raw.stream().map(i -> {
            List<ProfileView> mine = byItem.getOrDefault(i.getId(), List.of());
            return new MaterialRow(i.getId(), i.getCode(), i.getName(), i.getInci(), i.getCasNo(), i.isActive(), List.copyOf(usedBy.getOrDefault(i.getId(), Set.of())),
                    has(mine, RawMaterialStatus.APPROVED) ? "OK" : has(mine, RawMaterialStatus.PENDING) ? "PENDING" : "MISSING", mine);
        }).toList();
        List<ProfileView> all = rows.stream().flatMap(r -> r.profiles().stream()).toList();
        return new Overview((int) rows.stream().filter(r -> !r.usedBy().isEmpty()).count(),
                (int) rows.stream().filter(r -> !r.usedBy().isEmpty() && !"OK".equals(r.state())).count(),
                (int) all.stream().filter(p -> p.status() == RawMaterialStatus.PENDING).count(),
                (int) all.stream().filter(ProfileView::filingPending).count(), rows);
    }

    private static boolean has(List<ProfileView> list, RawMaterialStatus status) {
        return list.stream().anyMatch(p -> p.status() == status);
    }

    @Transactional(readOnly = true)
    public List<ProfileView> pending() {
        return views(profiles.findByStatusOrderById(RawMaterialStatus.PENDING));
    }

    @Transactional(readOnly = true)
    public List<ProfileView> filingPending() {
        return views(profiles.findByFilingProductsIsNotNullAndFilingAtIsNullOrderById());
    }

    @Transactional(readOnly = true)
    public List<ProfileView> exportRows() {
        return views(profiles.findAllByOrderByIdDesc());
    }

    @LocksFirst
    @Transactional
    public ProfileView register(Long itemId, RegisterReq req) {
        Item item = lockMaterial(itemId);
        List<RawMaterialComponent> lines = toComponents(req, (number, message) -> {
            throw new BizException(message);
        });
        String maker = req.makerName().trim();
        String grade = blankToNull(req.grade());
        if (profiles.findByItemIdOrderByIdDesc(itemId).stream().anyMatch(p -> p.getStatus() == RawMaterialStatus.PENDING && sameSource(p, maker, grade))) {
            throw new BizException(item.getName() + " 已有一份“" + maker + "”同规格的资料待签批，请先签批或退回");
        }
        RawMaterialProfile p = pendingProfile(itemId, req, docNo.next("RMF", time.today()), currentUser.usernameOrSystem(), time.now());
        profiles.save(p);
        lines.forEach(c -> c.setProfileId(p.getId()));
        components.saveAll(lines);
        audit.log("登记原料资料", p.getProfileNo(), describe(item, p, lines), p.getNote());
        return view(p);
    }

    static RawMaterialProfile pendingProfile(Long itemId, RegisterReq req, String profileNo, String by, LocalDateTime now) {
        RawMaterialProfile p = new RawMaterialProfile();
        p.setProfileNo(profileNo);
        p.setItemId(itemId);
        p.setKind(req.kind());
        p.setMakerName(req.makerName().trim());
        p.setTradeName(blankToNull(req.tradeName()));
        p.setGrade(blankToNull(req.grade()));
        p.setFileRef(blankToNull(req.fileRef()));
        p.setUseLimits(blankToNull(req.useLimits()));
        p.setNote(blankToNull(req.note()));
        p.setStatus(RawMaterialStatus.PENDING);
        p.setCreatedBy(by);
        p.setCreatedAt(now);
        return p;
    }

    /** 同一生产商、同一规格的旧资料随签批停用；生产商、规格或组成有变化的，记下要维护备案信息的成品。 */
    @LocksFirst
    @Transactional
    public ProfileView approve(Long itemId, Long id, ApproveReq req) {
        Item item = lockMaterial(itemId);
        RawMaterialProfile p = require(itemId, id, RawMaterialStatus.PENDING, "签批");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(p.getCreatedBy())) {
            throw new BizException("签批人不能是登记人");
        }
        // 化妆品生产用水不用提供原料安全信息（《化妆品原料安全信息报送指南》第三条）
        if (p.getKind() != RawMaterialKind.WATER && !attachments.existsByOwnerTypeAndOwnerId(OwnerType.RAW_MATERIAL, id)) {
            throw new BizException("还没有上传原料安全信息文件，不能签批。请先在这份资料的附件里上传");
        }
        List<RawMaterialCompositions.Composition> before = compositions.approved(List.of(itemId)).getOrDefault(itemId, List.of());
        List<RawMaterialComponent> mine = componentsOf(p);
        boolean changed = !before.isEmpty() && before.stream().noneMatch(b -> sameSource(b.profile(), p.getMakerName(), p.getGrade())
                && b.profile().getKind() == p.getKind() && content(b.components()).equals(content(mine)));
        List<String> replaced = new ArrayList<>();
        LocalDateTime now = time.now();
        for (RawMaterialCompositions.Composition b : before) {
            RawMaterialProfile old = b.profile();
            if (sameSource(old, p.getMakerName(), p.getGrade())) {
                retire(old, "由 " + p.getProfileNo() + " 替代", signer, now);
                replaced.add(old.getProfileNo());
            }
        }
        List<String> filed = changed ? filedProducts(itemId) : List.of();
        if (!filed.isEmpty()) {
            p.setFilingProducts(clip(filed));
        }
        p.setStatus(RawMaterialStatus.APPROVED);
        p.setSignedBy(signer.getUsername());
        p.setSignedAt(now);
        profiles.save(p);
        audit.log("签批原料资料", p.getProfileNo(), describe(item, p, mine) + (replaced.isEmpty() ? "" : "；替代 " + String.join("、", replaced))
                + (filed.isEmpty() ? "" : "；要维护备案信息的成品 " + p.getFilingProducts()));
        return view(p);
    }

    @LocksFirst
    @Transactional
    public ProfileView reject(Long itemId, Long id, NoteReq req) {
        Item item = lockMaterial(itemId);
        RawMaterialProfile p = require(itemId, id, RawMaterialStatus.PENDING, "退回");
        p.setStatus(RawMaterialStatus.REJECTED);
        p.setRejectNote(req.note().trim());
        profiles.save(p);
        audit.log("退回原料资料", p.getProfileNo(), item.getName() + "，" + p.getMakerName(), p.getRejectNote());
        return view(p);
    }

    /** 不再用这家生产商或这个规格。停用后它的组成不再参与配方校验。 */
    @LocksFirst
    @Transactional
    public ProfileView retire(Long itemId, Long id, RetireReq req) {
        Item item = lockMaterial(itemId);
        RawMaterialProfile p = require(itemId, id, RawMaterialStatus.APPROVED, "停用");
        AppUser signer = signature.verify(req.password());
        retire(p, req.reason().trim(), signer, time.now());
        audit.log("停用原料资料", p.getProfileNo(), item.getName() + "，" + p.getMakerName(), p.getRetireReason());
        return view(p);
    }

    /** 《化妆品注册备案资料管理规定》第四十二条：更新维护或者申请变更，由质量部门判断，这里只记怎么处理的。 */
    @LocksFirst
    @Transactional
    public ProfileView recordFiling(Long itemId, Long id, FilingNoteReq req) {
        Item item = lockMaterial(itemId);
        RawMaterialProfile p = find(itemId, id);
        if (!p.filingPending()) {
            throw new BizException("资料 " + p.getProfileNo() + " 没有待处理的备案信息维护");
        }
        p.setFilingNote(req.note().trim());
        p.setFilingBy(currentUser.usernameOrSystem());
        p.setFilingAt(time.now());
        profiles.save(p);
        audit.log("登记原料备案信息维护", p.getProfileNo(), item.getName() + "，成品 " + p.getFilingProducts(), p.getFilingNote());
        return view(p);
    }

    // ---------- 内部 ----------

    /** 组分从 1 编号，0 表示整份资料。登记遇错即抛出，导入则继续收集其余行的问题。 */
    static List<RawMaterialComponent> toComponents(RegisterReq req, BiConsumer<Integer, String> error) {
        List<ComponentReq> list = req.components() == null ? List.of() : req.components();
        boolean compound = req.kind() == RawMaterialKind.COMPOUND;
        if (compound && list.size() < 2) {
            error.accept(0, "复配原料要列出全部组分和含量，至少 2 个");
        }
        List<RawMaterialComponent> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        BigDecimal sum = BigDecimal.ZERO;
        boolean complete = true;
        for (ComponentReq c : list) {
            int number = out.size() + 1;
            String no = "第 " + number + " 个组分";
            if (req.kind() == RawMaterialKind.SINGLE || req.kind() == RawMaterialKind.WATER) {
                error.accept(number, req.kind().getLabel() + "不用列组分；有两种以上成分的请选“复配原料”");
            }
            RawMaterialComponent line = new RawMaterialComponent();
            line.setLineNo(number);
            line.setCnName(Objects.toString(c.cnName(), "").trim());
            line.setInciName(Objects.toString(c.inciName(), "").trim());
            line.setInciKey(RegulatoryService.key(c.inciName()));
            if (!line.getInciName().isEmpty() && (line.getInciKey().isEmpty() || line.getInciKey().length() > 200)) {
                error.accept(number, no + "的 INCI 名称不能用，请核对");
            }
            if (c.casNo() != null && !c.casNo().isBlank()) {
                line.setCasNo(CasNumber.normalize(c.casNo()).orElse(null));
                if (line.getCasNo() == null) {
                    error.accept(number, no + "的 CAS 号 " + c.casNo().trim() + " 格式或校验位不对");
                }
            }
            boolean duplicateInci = !line.getInciKey().isEmpty() && !seen.add(line.getInciKey());
            boolean duplicateCas = line.getCasNo() != null && !seen.add(line.getCasNo());
            if (duplicateInci || duplicateCas) {
                error.accept(number, no + "（" + line.getCnName() + "）和前面的重复，请合并成一行");
            }
            if (c.pct() == null) {
                complete = false;
            } else {
                if (c.maxPct() != null && c.maxPct().compareTo(c.pct()) < 0) {
                    error.accept(number, no + "的含量上限不能小于含量");
                }
                sum = sum.add(c.pct());
            }
            line.setPct(c.pct());
            line.setMaxPct(c.maxPct());
            out.add(line);
        }
        String total = sum.stripTrailingZeros().toPlainString();
        if (complete && compound && sum.subtract(HUNDRED).abs().compareTo(SUM_TOLERANCE) > 0) {
            error.accept(0, "组分含量合计是 " + total + "%，应为 100%。请核对有没有漏列溶剂、防腐剂等组分");
        } else if (complete && sum.subtract(HUNDRED).compareTo(SUM_TOLERANCE) > 0) {
            error.accept(0, "组分含量合计是 " + total + "%，不能超过 100%");
        }
        return out;
    }

    /** 登记查重、签批替代和导入分组都按同一来源判断。 */
    record Source(String maker, String grade) {
        Source {
            maker = RegulatoryService.key(maker);
            grade = RegulatoryService.key(grade);
        }
    }

    static Source sourceOf(RawMaterialProfile p) {
        return new Source(p.getMakerName(), p.getGrade());
    }

    private static boolean sameSource(RawMaterialProfile p, String maker, String grade) {
        return sourceOf(p).equals(new Source(maker, grade));
    }

    private static Set<String> content(List<RawMaterialComponent> list) {
        return list.stream().map(c -> c.getInciKey() + "|" + Objects.toString(c.getCasNo(), "") + "|" + plain(c.getPct()) + "|" + plain(c.limitShare())).collect(Collectors.toSet());
    }

    private void retire(RawMaterialProfile p, String reason, AppUser by, LocalDateTime now) {
        p.setStatus(RawMaterialStatus.RETIRED);
        p.setRetireReason(reason);
        p.setRetiredBy(by.getUsername());
        p.setRetiredAt(now);
        profiles.save(p);
    }

    private List<String> filedProducts(Long itemId) {
        Set<String> used = usage.byMaterial().getOrDefault(itemId, Set.of());
        if (used.isEmpty()) {
            return List.of();
        }
        Map<Long, String> codes = items.findByItemTypeAndActiveTrueAndCodeIn(ItemType.FG, List.copyOf(used)).stream().collect(Collectors.toMap(Item::getId, Item::getCode));
        return filings.findByFgItemIdInAndStatus(codes.keySet(), FilingStatus.FILED).stream().map(f -> codes.get(f.getFgItemId())).distinct().sorted().toList();
    }

    /** 列宽 1000，放不下的写总数。 */
    private static String clip(List<String> codes) {
        String all = String.join("、", codes);
        if (all.length() <= 1000) {
            return all;
        }
        int cut = all.lastIndexOf('、', 960);
        return all.substring(0, cut) + " 等共 " + codes.size() + " 个";
    }

    private Item lockMaterial(Long itemId) {
        Item item = items.lockById(itemId).orElseThrow(() -> BizException.notFound("原料"));
        if (item.getItemType() != ItemType.RM) {
            throw new BizException(item.getName() + " 不是原料，不用登记原料资料");
        }
        return item;
    }

    private RawMaterialProfile find(Long itemId, Long id) {
        return profiles.findById(id).filter(x -> x.getItemId().equals(itemId)).orElseThrow(() -> BizException.notFound("原料资料"));
    }

    private RawMaterialProfile require(Long itemId, Long id, RawMaterialStatus need, String action) {
        RawMaterialProfile p = find(itemId, id);
        if (p.getStatus() != need) {
            throw new BizException("资料 " + p.getProfileNo() + " 当前为" + p.getStatus().getLabel() + "，不能" + action);
        }
        return p;
    }

    private List<RawMaterialComponent> componentsOf(RawMaterialProfile p) {
        return components.findByProfileIdInOrderByProfileIdAscLineNoAsc(List.of(p.getId()));
    }

    private static String describe(Item item, RawMaterialProfile p, List<RawMaterialComponent> lines) {
        return item.getCode() + " " + item.getName() + "，" + p.getKind().getLabel() + "，生产商 " + p.getMakerName() + (p.getGrade() == null ? "" : "，规格 " + p.getGrade())
                + (lines.isEmpty() ? "" : "；组成 " + lines.stream().map(c -> c.getCnName() + " " + plain(c.getPct()) + "%" + (c.getMaxPct() == null ? "" : "（上限 " + plain(c.getMaxPct()) + "%）")).collect(Collectors.joining("、")));
    }

    private ProfileView view(RawMaterialProfile p) {
        return views(List.of(p)).get(0);
    }

    private List<ProfileView> views(List<RawMaterialProfile> list) {
        return list.isEmpty() ? List.of() : views(list, items.findAllById(list.stream().map(RawMaterialProfile::getItemId).distinct().toList()));
    }

    private List<ProfileView> views(List<RawMaterialProfile> list, List<Item> materials) {
        Map<Long, Item> im = materials.stream().collect(Collectors.toMap(Item::getId, i -> i));
        Map<Long, List<RawMaterialComponent>> lines = compositions.componentsOf(list);
        return list.stream().map(p -> {
            Item i = im.get(p.getItemId());
            return new ProfileView(p.getId(), p.getProfileNo(), i.getId(), i.getCode(), i.getName(), p.getKind(), p.getKind().getLabel(), p.getMakerName(), p.getTradeName(),
                    p.getGrade(), p.getFileRef(), p.getUseLimits(), p.getNote(), p.getStatus(), p.getStatus().getLabel(), p.getCreatedBy(), p.getCreatedAt(), p.getSignedBy(), p.getSignedAt(),
                    p.getRejectNote(), p.getRetireReason(), p.getRetiredBy(), p.getRetiredAt(), p.getFilingProducts(), p.getFilingNote(), p.getFilingBy(), p.getFilingAt(), p.filingPending(),
                    lines.getOrDefault(p.getId(), List.of()).stream().map(c -> new ComponentView(c.getCnName(), c.getInciName(), c.getCasNo(), c.getPct(), c.getMaxPct())).toList());
        }).toList();
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
