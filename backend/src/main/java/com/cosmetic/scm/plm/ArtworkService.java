package com.cosmetic.scm.plm;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ArtworkStatus;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.LabelCheckItem;
import com.cosmetic.scm.domain.LabelCheckResult;
import com.cosmetic.scm.domain.LabelMakerMark;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 标签设计稿评审：按包材分版本，关联成品和提交时的生效配方版本，登记标签上标注的生产企业。QSO 按 {@link LabelCheckItem} 逐项评审、
 * 上传了设计稿才能批准（不能是提交人），新版批准后旧版替代。配方变了，已批准的设计稿要重新评审。系统不判断设计稿内容，只管评审过程。规则见 docs/PLM-默认规则.md。
 */
@Service
@RequiredArgsConstructor
public class ArtworkService {

    private final com.cosmetic.scm.common.PlmPolicies policies;

    /** V71 以前的评审清单，只用来显示旧版本勾过的项目。 */
    private static final Map<String, String> LEGACY_CHECKLIST = new LinkedHashMap<>();

    static {
        LEGACY_CHECKLIST.put("INGREDIENTS", "全成分表与生效配方一致");
        LEGACY_CHECKLIST.put("FILING", "备案或注册编号正确");
        LEGACY_CHECKLIST.put("NET", "净含量正确");
        LEGACY_CHECKLIST.put("USAGE", "使用方法完整");
        LEGACY_CHECKLIST.put("WARNING", "警示用语完整");
        LEGACY_CHECKLIST.put("COMPANY", "注册人和生产企业信息正确");
        LEGACY_CHECKLIST.put("BATCH", "批号和限期使用日期的位置已留出");
    }

    private final LabelArtworkRepository artworks;
    private final LabelArtworkMakerRepository makers;
    private final LabelArtworkCheckRepository checks;
    private final FormulaVersionRepository versions;
    private final ItemRepository items;
    private final AttachmentRepository attachments;
    private final MasterService master;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final ChangeRequestRepository changeRequests;

    @org.springframework.beans.factory.annotation.Value("${scm.change.require-for-artwork:false}")
    private boolean requireChange;

    /** changeId：关联的变更；打开 scm.change.require-for-artwork 后，改版（第 2 版起）必填。 */
    public record CreateReq(@NotNull(message = "请选择包材") Long pkItemId, @NotNull(message = "请选择成品") Long fgItemId,
                            @NotBlank(message = "请写明设计稿内容或改了什么") @Size(max = 300) String changeNote, Long changeId,
                            @NotNull(message = "请选择这个包材的标签有没有标注生产企业") LabelMakerMark makerMark, List<@Valid @NotNull MakerReq> makers) {
    }

    /** codeHint：标注多家时怎么看出具体是哪一家。 */
    public record MakerReq(@NotNull(message = "请选择生产企业") Long partnerId, @Size(max = 100) String codeHint) {
    }

    /** 补登或更正标签上标注的生产企业，改的是登记，不是设计稿。 */
    public record MakersReq(@NotNull(message = "请选择这个包材的标签有没有标注生产企业") LabelMakerMark makerMark, List<@Valid @NotNull MakerReq> makers,
                            @NotBlank(message = "请写明原因") @Size(max = 300) String note, @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 能关联设计稿的变更类型。 */
    public static final java.util.Set<com.cosmetic.scm.domain.ChangeType> LINKABLE = java.util.EnumSet.of(com.cosmetic.scm.domain.ChangeType.LABEL,
            com.cosmetic.scm.domain.ChangeType.PACKAGE, com.cosmetic.scm.domain.ChangeType.FORMULA);

    public record CheckReq(@NotNull LabelCheckItem item, @NotNull(message = "请逐项选择审核结果") LabelCheckResult result, @Size(max = 300) String note) {
    }

    public record ApproveReq(@NotNull(message = "请逐项审核") List<@Valid @NotNull CheckReq> items, @NotBlank(message = "请输入签批密码") String password) {
    }

    /** items：已审核的项目，可以不全。 */
    public record RejectReq(@NotBlank(message = "请写明原因") @Size(max = 300) String note, List<@Valid @NotNull CheckReq> items) {
    }

    public record CheckItem(String code, String label) {
    }

    /** canOmit：可以选“本包材不标注”。 */
    public record LabelItem(LabelCheckItem code, String label, String basis, String hint, boolean canOmit) {
    }

    public record MakerView(Long partnerId, String name, String address, String licenseNo, String codeHint) {
    }

    public record CheckView(LabelCheckItem item, String label, LabelCheckResult result, String resultLabel, String note) {
    }

    /** checked：V71 以前批准时勾过的项目名称。stale：已批准的版本对应的配方已不是现行生效版本，要重新评审。 */
    public record ArtworkView(Long id, String artworkNo, Long pkItemId, String pkCode, String pkName, Long fgItemId, String fgCode, String fgName,
                              Long formulaVersionId, Integer formulaVersionNo, int versionNo, ArtworkStatus status, String statusLabel, boolean stale,
                              String changeNote, List<String> checked, List<CheckView> checks, LabelMakerMark makerMark, List<MakerView> makers,
                              String fgFilingNo, String fgNetContent, String rejectNote, String createdBy, LocalDateTime createdAt, String approvedBy, LocalDateTime approvedAt,
                              Long changeId, String changeNo) {
    }

    public record Overview(List<ArtworkView> artworks, List<LabelItem> checklist) {
    }

    @Transactional(readOnly = true)
    public Overview list() {
        return new Overview(views(artworks.findTop300ByOrderByIdDesc()), java.util.Arrays.stream(LabelCheckItem.values())
                .map(i -> new LabelItem(i, i.getLabel(), i.getBasis(), i.getHint(), i.canOmit())).toList());
    }

    @Transactional(readOnly = true)
    public List<ArtworkView> listAll() {
        return views(artworks.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ArtworkView> pending() {
        return views(artworks.findByStatusInOrderById(List.of(ArtworkStatus.PENDING)));
    }

    /** 已批准、但配方已经变了的设计稿。 */
    @Transactional(readOnly = true)
    public List<ArtworkView> stale() {
        return views(artworks.findByStatusInOrderById(List.of(ArtworkStatus.APPROVED))).stream().filter(ArtworkView::stale).toList();
    }

    /** 包材现行（已批准）的设计稿。 */
    @Transactional(readOnly = true)
    public java.util.Optional<ArtworkView> current(Long pkItemId) {
        return artworks.findFirstByPkItemIdAndStatus(pkItemId, ArtworkStatus.APPROVED).map(a -> views(List.of(a)).get(0));
    }

    @Transactional
    public ArtworkView create(CreateReq req) {
        // 关联变更时先锁变更行（事务第一句），和关闭变更互斥；再锁包材行，同一包材只能有一版待签批
        ChangeRequest change = req.changeId() == null ? null : changeRequests.lockById(req.changeId()).orElseThrow(() -> BizException.notFound("变更"));
        if (change != null) {
            if (change.getStatus() != com.cosmetic.scm.domain.ChangeStatus.APPROVED) {
                boolean notYet = change.getStatus() == com.cosmetic.scm.domain.ChangeStatus.SUBMITTED || change.getStatus() == com.cosmetic.scm.domain.ChangeStatus.ASSESSED;
                throw new BizException("变更 " + change.getChangeNo() + " 当前为" + change.getStatus().getLabel() + (notYet ? "，批准后才能关联设计稿" : "，不能再关联设计稿"));
            }
            if (!LINKABLE.contains(change.getChangeType())) {
                throw new BizException("变更 " + change.getChangeNo() + " 是" + change.getChangeType().getLabel() + "变更，设计稿只能关联标签、包材或配方变更");
            }
        }
        Item pk = items.lockById(req.pkItemId()).orElseThrow(() -> BizException.notFound("包材"));
        if (pk.getItemType() != ItemType.PK) {
            throw new BizException(pk.getName() + " 不是包材");
        }
        Item fg = lookup.item(req.fgItemId());
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        FormulaVersion v = versions.findFirstByFgItemIdAndStatus(fg.getId(), FormulaStatus.EFFECTIVE)
                .orElseThrow(() -> new BizException(fg.getName() + " 还没有生效配方，成分表无从核对"));
        if (master.versionLines(v.getId()).stream().noneMatch(l -> l.getItemId().equals(pk.getId()))) {
            throw new BizException(pk.getName() + " 不在 " + fg.getName() + " 的生效配方里");
        }
        if (artworks.findFirstByPkItemIdAndStatus(pk.getId(), ArtworkStatus.PENDING).isPresent()) {
            throw new BizException(pk.getName() + " 已有一版设计稿待签批，签批或退回后再提交");
        }
        int nextVersion = artworks.maxVersion(pk.getId()) + 1;
        if (change == null && (requireChange || policies.enabled("CHANGE_FOR_ARTWORK")) && nextVersion > 1) {
            throw new BizException(pk.getName() + " 已有设计稿，改版要先关联一项已批准的标签、包材或配方变更，请先到“变更控制”提出并批准");
        }
        List<LabelArtworkMaker> marked = toMakers(req.makerMark(), req.makers());
        LabelArtwork a = new LabelArtwork();
        a.setArtworkNo(docNo.next("LA", time.today()));
        a.setPkItemId(pk.getId());
        a.setFgItemId(fg.getId());
        a.setFormulaVersionId(v.getId());
        a.setVersionNo(nextVersion);
        a.setChangeId(change == null ? null : change.getId());
        a.setStatus(ArtworkStatus.PENDING);
        a.setChangeNote(req.changeNote().trim());
        a.setCreatedBy(currentUser.usernameOrSystem());
        a.setCreatedAt(time.now());
        a.setMakerMark(req.makerMark());
        artworks.save(a);
        saveMakers(a, marked);
        audit.log("提交标签设计稿", a.getArtworkNo(), pk.getCode() + " 第 " + a.getVersionNo() + " 版，" + fg.getCode() + " V" + v.getVersionNo() + "：" + a.getChangeNote()
                + (change == null ? "" : "，关联变更 " + change.getChangeNo()) + "，标签上的生产企业：" + makerText(a.getMakerMark(), marked));
        return views(List.of(a)).get(0);
    }

    @Transactional
    public ArtworkView approve(Long id, ApproveReq req) {
        LabelArtwork a = lock(id);
        requirePending(a, "批准");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(a.getCreatedBy())) {
            throw new BizException("批准人不能是提交人");
        }
        if (a.getMakerMark() == null) {
            throw new BizException("还没有登记标签上标注的生产企业，请先在设计稿详情里登记");
        }
        Map<LabelCheckItem, CheckReq> byItem = byItem(req.items());
        List<String> missing = java.util.Arrays.stream(LabelCheckItem.values()).filter(i -> !byItem.containsKey(i)).map(LabelCheckItem::getLabel).toList();
        if (!missing.isEmpty()) {
            throw new BizException("还有项目没审核：" + String.join("、", missing));
        }
        List<String> fix = byItem.values().stream().filter(c -> c.result() == LabelCheckResult.FIX).map(c -> c.item().getLabel()).toList();
        if (!fix.isEmpty()) {
            throw new BizException("有要修改的项目，不能批准，请退回：" + String.join("、", fix));
        }
        boolean makerPass = byItem.get(LabelCheckItem.MANUFACTURER).result() == LabelCheckResult.PASS;
        if (makerPass != (a.getMakerMark() == LabelMakerMark.LISTED)) {
            throw new BizException(makerPass ? "设计稿登记的是不标注生产企业，生产企业一项不能选“符合”；登记错了先更正登记"
                    : "设计稿登记了标签上的生产企业，生产企业一项不能选“本包材不标注”；登记错了先更正登记");
        }
        if (!attachments.existsByOwnerTypeAndOwnerId(OwnerType.LABEL_ARTWORK, a.getId())) {
            throw new BizException("还没有上传设计稿文件，不能批准");
        }
        // 提交以后配方又变了：成分表是按旧配方核对的
        Long effective = versions.findFirstByFgItemIdAndStatus(a.getFgItemId(), FormulaStatus.EFFECTIVE).map(FormulaVersion::getId).orElse(null);
        if (!a.getFormulaVersionId().equals(effective)) {
            throw new BizException("提交后成品的生效配方变了，请退回后按新配方重新提交");
        }
        artworks.findFirstByPkItemIdAndStatus(a.getPkItemId(), ArtworkStatus.APPROVED).ifPresent(old -> {
            old.setStatus(ArtworkStatus.SUPERSEDED);
            artworks.save(old);
        });
        a.setStatus(ArtworkStatus.APPROVED);
        a.setApprovedBy(signer.getUsername());
        a.setApprovedAt(time.now());
        artworks.save(a);
        saveChecks(a, byItem);
        String omitted = byItem.values().stream().filter(c -> c.result() == LabelCheckResult.NA).map(c -> c.item().getLabel()).collect(Collectors.joining("、"));
        audit.log("批准标签设计稿", a.getArtworkNo(), lookup.item(a.getPkItemId()).getCode() + " 第 " + a.getVersionNo() + " 版，" + LabelCheckItem.values().length + " 项逐项审核"
                + (omitted.isEmpty() ? "" : "，本包材不标注：" + omitted));
        return views(List.of(a)).get(0);
    }

    @Transactional
    public ArtworkView reject(Long id, RejectReq req) {
        LabelArtwork a = lock(id);
        requirePending(a, "退回");
        Map<LabelCheckItem, CheckReq> byItem = byItem(req.items() == null ? List.of() : req.items());
        a.setStatus(ArtworkStatus.REJECTED);
        a.setRejectNote(req.note().trim());
        artworks.save(a);
        saveChecks(a, byItem);
        audit.log("退回标签设计稿", a.getArtworkNo(), lookup.item(a.getPkItemId()).getCode() + " 第 " + a.getVersionNo() + " 版", req.note().trim());
        return views(List.of(a)).get(0);
    }

    /**
     * 补登或更正标签上标注的生产企业（V71 以前的设计稿没有登记，或登记时选错）。待签批、已批准、已替代的都能改，
     * 因为按旧版印刷的包材可能还在用。放行时读的是已提交的登记，改了不影响已放行批次的核对结果。
     */
    @Transactional
    @LocksFirst
    public ArtworkView declareMakers(Long id, MakersReq req) {
        LabelArtwork a = lock(id);
        if (a.getStatus() == ArtworkStatus.REJECTED) {
            throw new BizException("设计稿 " + a.getArtworkNo() + " 已退回，请提交新版");
        }
        signature.verify(req.password());
        String before = makerText(a.getMakerMark(), makers.findByArtworkIdInOrderById(List.of(id)));
        List<LabelCheckResult> reviewed = checks.findByArtworkIdInOrderById(List.of(id)).stream().filter(c -> c.getItem() == LabelCheckItem.MANUFACTURER)
                .map(LabelArtworkCheck::getResult).toList();
        if (!reviewed.isEmpty() && (reviewed.get(0) == LabelCheckResult.PASS) != (req.makerMark() == LabelMakerMark.LISTED)) {
            throw new BizException("和这一版的审核结果不一致：生产企业一项审核为“" + reviewed.get(0).getLabel() + "”，请提交新版重新审核");
        }
        List<LabelArtworkMaker> marked = toMakers(req.makerMark(), req.makers());
        makers.deleteByArtworkId(id);
        a.setMakerMark(req.makerMark());
        artworks.save(a);
        saveMakers(a, marked);
        audit.log("登记标签标注的生产企业", a.getArtworkNo(), "第 " + a.getVersionNo() + " 版，" + before + " → " + makerText(a.getMakerMark(), marked), req.note().trim());
        return views(List.of(a)).get(0);
    }

    private List<LabelArtworkMaker> toMakers(LabelMakerMark mark, List<MakerReq> req) {
        List<MakerReq> list = req == null ? List.of() : req;
        if (mark == LabelMakerMark.NONE) {
            if (!list.isEmpty()) {
                throw new BizException("选了不标注生产企业，就不要再选企业");
            }
            return List.of();
        }
        if (list.isEmpty()) {
            throw new BizException("请选择标签上标注的生产企业");
        }
        if (list.stream().map(MakerReq::partnerId).distinct().count() != list.size()) {
            throw new BizException("同一家生产企业选了两次");
        }
        return list.stream().map(r -> {
            Partner p = lookup.partner(r.partnerId());
            if (p.getKind() != PartnerKind.OEM && p.getKind() != PartnerKind.OWN_FACTORY) {
                throw new BizException(p.getName() + " 不是受托生产企业或自有工厂");
            }
            String hint = r.codeHint() == null || r.codeHint().isBlank() ? null : r.codeHint().trim();
            if (list.size() > 1 && hint == null) {
                throw new BizException("标签上标注了多家生产企业，请写明怎么看出是 " + p.getName() + " 生产的（如批号开头的代码）");
            }
            LabelArtworkMaker m = new LabelArtworkMaker();
            m.setPartnerId(p.getId());
            m.setName(p.getName());
            m.setAddress(p.getAddress());
            m.setLicenseNo(p.getLicenseNo());
            m.setCodeHint(hint);
            return m;
        }).toList();
    }

    private void saveMakers(LabelArtwork a, List<LabelArtworkMaker> list) {
        list.forEach(m -> m.setArtworkId(a.getId()));
        makers.saveAll(list);
    }

    private static String makerText(LabelMakerMark mark, List<LabelArtworkMaker> list) {
        return mark == null ? "未登记" : mark == LabelMakerMark.NONE ? "不标注"
                : list.stream().map(m -> m.getName() + (m.getCodeHint() == null ? "" : "（" + m.getCodeHint() + "）")).collect(Collectors.joining("、"));
    }

    private static Map<LabelCheckItem, CheckReq> byItem(List<CheckReq> items) {
        Map<LabelCheckItem, CheckReq> out = new java.util.EnumMap<>(LabelCheckItem.class);
        for (CheckReq c : items) {
            if (out.put(c.item(), c) != null) {
                throw new BizException("审核项目重复：" + c.item().getLabel());
            }
            if (c.result() == LabelCheckResult.NA && !c.item().canOmit()) {
                throw new BizException(c.item().getLabel() + "必须审核，不能选“本包材不标注”");
            }
            if (c.result() != LabelCheckResult.PASS && (c.note() == null || c.note().isBlank())) {
                throw new BizException(c.item().getLabel() + "选了“" + c.result().getLabel() + "”，请写明" + (c.result() == LabelCheckResult.FIX ? "要改什么" : "标在哪里或为什么不用标"));
            }
        }
        return out;
    }

    private void saveChecks(LabelArtwork a, Map<LabelCheckItem, CheckReq> byItem) {
        checks.saveAll(byItem.values().stream().map(c -> {
            LabelArtworkCheck x = new LabelArtworkCheck();
            x.setArtworkId(a.getId());
            x.setItem(c.item());
            x.setResult(c.result());
            x.setNote(c.note() == null || c.note().isBlank() ? null : c.note().trim());
            return x;
        }).toList());
    }

    /** 单个设计稿的视图（含是否要重新评审）。 */
    @Transactional(readOnly = true)
    public ArtworkView view(LabelArtwork a) {
        return views(List.of(a)).get(0);
    }

    /** 一批设计稿的视图，一次查完。 */
    @Transactional(readOnly = true)
    public List<ArtworkView> viewAll(List<LabelArtwork> list) {
        return views(list);
    }

    private LabelArtwork lock(Long id) {
        return artworks.lockById(id).orElseThrow(() -> BizException.notFound("标签设计稿"));
    }

    private static void requirePending(LabelArtwork a, String action) {
        if (a.getStatus() != ArtworkStatus.PENDING) {
            throw new BizException("设计稿 " + a.getArtworkNo() + " 当前为" + a.getStatus().getLabel() + "，不能" + action);
        }
    }

    private List<ArtworkView> views(List<LabelArtwork> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Item> itemMap = lookup.itemMap();
        List<Long> ids = list.stream().map(LabelArtwork::getId).toList();
        Map<Long, List<MakerView>> makerMap = makers.findByArtworkIdInOrderById(ids).stream().collect(Collectors.groupingBy(LabelArtworkMaker::getArtworkId,
                Collectors.mapping(m -> new MakerView(m.getPartnerId(), m.getName(), m.getAddress(), m.getLicenseNo(), m.getCodeHint()), Collectors.toList())));
        Map<Long, List<CheckView>> checkMap = checks.findByArtworkIdInOrderById(ids).stream().collect(Collectors.groupingBy(LabelArtworkCheck::getArtworkId,
                Collectors.mapping(c -> new CheckView(c.getItem(), c.getItem().getLabel(), c.getResult(), c.getResult().getLabel(), c.getNote()), Collectors.toList())));
        Map<Long, FormulaVersion> vmap = new HashMap<>();
        versions.findAllById(list.stream().map(LabelArtwork::getFormulaVersionId).distinct().toList()).forEach(v -> vmap.put(v.getId(), v));
        Map<Long, String> changeNos = new HashMap<>();
        changeRequests.findAllById(list.stream().map(LabelArtwork::getChangeId).filter(java.util.Objects::nonNull).distinct().toList())
                .forEach(c -> changeNos.put(c.getId(), c.getChangeNo()));
        Map<Long, Long> effective = versions.findByStatus(FormulaStatus.EFFECTIVE).stream().collect(Collectors.toMap(FormulaVersion::getFgItemId, FormulaVersion::getId, (x, y) -> x));
        return list.stream().map(a -> {
            Item pk = itemMap.get(a.getPkItemId());
            Item fg = itemMap.get(a.getFgItemId());
            boolean stale = a.getStatus() == ArtworkStatus.APPROVED && !a.getFormulaVersionId().equals(effective.get(a.getFgItemId()));
            List<String> checked = a.getChecklist() == null || a.getChecklist().isBlank() ? List.of() : java.util.Arrays.stream(a.getChecklist().split(","))
                    .map(c -> LEGACY_CHECKLIST.getOrDefault(c, c)).toList();
            FormulaVersion v = vmap.get(a.getFormulaVersionId());
            return new ArtworkView(a.getId(), a.getArtworkNo(), a.getPkItemId(), pk.getCode(), pk.getName(), a.getFgItemId(), fg.getCode(), fg.getName(), a.getFormulaVersionId(),
                    v == null ? null : v.getVersionNo(), a.getVersionNo(), a.getStatus(), a.getStatus().getLabel(), stale, a.getChangeNote(), checked,
                    checkMap.getOrDefault(a.getId(), List.of()), a.getMakerMark(), makerMap.getOrDefault(a.getId(), List.of()), fg.getFilingNo(), com.cosmetic.scm.sales.SalesRecordService.netContentOf(fg), a.getRejectNote(),
                    a.getCreatedBy(), a.getCreatedAt(), a.getApprovedBy(), a.getApprovedAt(), a.getChangeId(), changeNos.get(a.getChangeId()));
        }).toList();
    }
}
