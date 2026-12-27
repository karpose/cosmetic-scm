package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ComplianceDocStatus;
import com.cosmetic.scm.domain.ComplianceDocType;
import com.cosmetic.scm.domain.EfficacyClaim;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.rules.EvidenceRule;
import com.cosmetic.scm.domain.rules.FormulaCompliance;
import com.cosmetic.scm.master.BomLine;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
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
 * 产品合规资料：安全评估、检验报告、功效宣称依据、标签，都对应配方版本。配方变了，旧版本的资料就要重新评估。
 * 登记后由质量安全负责人签批，不能是登记人。报告文件作为附件，系统不判断报告内容对不对。
 */
@Service
@RequiredArgsConstructor
public class ComplianceService {

    private static final BigDecimal LABEL_ORDER_LINE = new BigDecimal("0.1");

    private final ComplianceDocRepository docs;
    private final FormulaVersionRepository versions;
    private final FormulaLineRepository formulaLines;
    private final SafetyAssessorRepository assessors;
    private final MasterService master;
    private final MasterLookup lookup;
    private final AttachmentRepository attachments;
    private final EvidenceLines evidenceLines;
    private final ProductClaimRepository claims;
    private final com.cosmetic.scm.master.ItemRepository items;
    private final com.cosmetic.scm.master.RawMaterialCompositions compositions;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record CreateReq(@NotNull(message = "请选择成品") Long fgItemId, @NotNull(message = "请选择资料类型") ComplianceDocType docType,
                            Long formulaVersionId, @NotBlank(message = "请填写标题") @Size(max = 120) String title,
                            @Size(max = 300) String claim, @NotBlank(message = "请填写评估人或出具机构") @Size(max = 100) String evaluator,
                            @NotNull(message = "请选择日期") LocalDate docDate, @Size(max = 500) String note,
                            @Valid EvidenceLines.EvidenceReq evidence,
                            Long assessorId, @Size(max = 16) String safetyVersion,
                            @Size(max = 16) String preservativeStatus, @Size(max = 300) String preservativeBasis,
                            @Size(max = 16) String compatibilityStatus, @Size(max = 300) String compatibilityBasis) {
        /** 安全评估和标签没有逐项内容。 */
        public CreateReq(Long fgItemId, ComplianceDocType docType, Long formulaVersionId, String title, String claim, String evaluator, LocalDate docDate, String note) {
            this(fgItemId, docType, formulaVersionId, title, claim, evaluator, docDate, note, null, null, null, null, null, null, null);
        }

        public CreateReq(Long fgItemId, ComplianceDocType docType, Long formulaVersionId, String title, String claim, String evaluator, LocalDate docDate, String note,
                         EvidenceLines.EvidenceReq evidence) {
            this(fgItemId, docType, formulaVersionId, title, claim, evaluator, docDate, note, evidence, null, null, null, null, null, null);
        }
    }

    /** physicalOnly：标签上写明仅具物理作用；hairOnly：作用部位只有头发。 */
    public record ClaimReq(@NotNull(message = "请选择宣称的功效") EfficacyClaim claim, @Size(max = 200) String detail, boolean physicalOnly, boolean hairOnly) {
    }

    public record ClaimsReq(@Valid @NotNull(message = "请选择宣称的功效") @Size(min = 1, max = 40, message = "请选择宣称的功效") List<@NotNull ClaimReq> claims) {
    }

    public record SummaryReq(@NotNull(message = "请选择公布日期") LocalDate publishedOn, @NotBlank(message = "请写明公布在哪里，如备案平台的产品页") @Size(max = 200) String ref) {
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record NoteReq(@NotBlank(message = "请写明原因") @Size(max = 300) String note) {
    }

    public record DocView(Long id, String docNo, Long fgItemId, String fgCode, String fgName, Long formulaVersionId, Integer versionNo, ComplianceDocType docType,
                          String docTypeLabel, String title, String claim, String evaluator, LocalDate docDate, String note, ComplianceDocStatus status, String statusLabel,
                          String rejectNote, String voidReason, String signedBy, LocalDateTime signedAt, String createdBy, LocalDateTime createdAt,
                          String factoryName, String sampleLot, List<EvidenceLines.TestView> tests, List<EvidenceLines.EvalView> evals,
                          Long sharedFromId, String shareNote, LocalDate summaryDate, String summaryRef,
                          Long assessorId, String assessorName, String safetyVersion,
                          String preservativeStatus, String preservativeBasis, String compatibilityStatus, String compatibilityBasis) {
    }

    /** 状态：OK 当前版本已签批；STALE 有旧版本的，配方变了要重新评估；PENDING 待签批；MISSING 没有。 */
    public record ProductStatus(Long fgItemId, String fgCode, String fgName, Long versionId, Integer versionNo, String safety, String efficacy, String label) {
        public boolean complete() {
            return "OK".equals(safety) && "OK".equals(label);
        }
    }

    /** 一种成分。itemCode：来自哪些原料，几种原料里都有的合并成一行；from：复配原料的名称，单一成分的为空。 */
    public record Ingredient(String itemCode, String itemName, String inci, BigDecimal pct, String from) {
    }

    /** 按含量排序的全成分表草稿。problems 是生成时发现的问题，要人工核对。 */
    public record IngredientList(Long fgItemId, String fgName, Integer versionNo, List<Ingredient> lines, String text, List<String> problems) {
    }

    @Transactional(readOnly = true)
    public List<DocView> list() {
        return views(docs.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<DocView> listByItem(Long fgItemId) {
        return views(docs.findByFgItemIdOrderByIdDesc(fgItemId));
    }

    @Transactional(readOnly = true)
    public long pendingDocCount() {
        return docs.countByStatus(ComplianceDocStatus.PENDING);
    }

    /** 按产品列：其他规格共用主规格的资料，不单独列。 */
    @Transactional(readOnly = true)
    public List<ProductStatus> statuses() {
        List<Item> fg = lookup.itemMap().values().stream().filter(i -> i.getItemType() == ItemType.FG && i.isActive() && i.getMainItemId() == null)
                .sorted(Comparator.comparing(Item::getCode)).toList();
        if (fg.isEmpty()) {
            return List.of();
        }
        Map<Long, FormulaVersion> effective = versions.findByStatus(FormulaStatus.EFFECTIVE).stream().collect(Collectors.toMap(FormulaVersion::getFgItemId, v -> v, (a, b) -> a));
        Map<Long, List<ComplianceDoc>> byItem = docs.findByFgItemIdInAndStatusIn(fg.stream().map(Item::getId).toList(), List.of(ComplianceDocStatus.APPROVED, ComplianceDocStatus.PENDING))
                .stream().collect(Collectors.groupingBy(ComplianceDoc::getFgItemId));
        return fg.stream().map(i -> {
            FormulaVersion v = effective.get(i.getId());
            List<ComplianceDoc> mine = byItem.getOrDefault(i.getId(), List.of());
            Long vid = v == null ? null : v.getId();
            return new ProductStatus(i.getId(), i.getCode(), i.getName(), vid, v == null ? null : v.getVersionNo(),
                    state(mine, ComplianceDocType.SAFETY, vid), state(mine, ComplianceDocType.EFFICACY, vid), state(mine, ComplianceDocType.LABEL, vid));
        }).toList();
    }

    private static String state(List<ComplianceDoc> mine, ComplianceDocType type, Long versionId) {
        List<ComplianceDoc> ofType = mine.stream().filter(d -> d.getDocType() == type).toList();
        if (ofType.stream().anyMatch(d -> d.getStatus() == ComplianceDocStatus.APPROVED && d.getFormulaVersionId().equals(versionId))) {
            return "OK";
        }
        if (ofType.stream().anyMatch(d -> d.getStatus() == ComplianceDocStatus.PENDING && d.getFormulaVersionId().equals(versionId))) {
            return "PENDING";
        }
        return ofType.stream().anyMatch(d -> d.getStatus() == ComplianceDocStatus.APPROVED) ? "STALE" : "MISSING";
    }

    /** 这个配方版本还缺什么（放行开关打开时用）。安全评估和标签必须有，功效依据不是每个产品都要。 */
    @Transactional(readOnly = true)
    public List<String> missingFor(Long fgItemId, Long versionId) {
        // 其他规格的资料登记在主规格上；关联之前自己登记过的也算
        FormulaVersion v = versionId == null ? null : versions.findById(versionId).orElse(null);
        return missingIn(docs.findByFgItemIdInAndStatusIn(List.of(fgItemId, lookup.item(fgItemId).productItemId()),
                List.of(ComplianceDocStatus.APPROVED, ComplianceDocStatus.PENDING)), v == null ? List.of() : List.of(v.getId(), v.productVersionId()));
    }

    /** 投产准备（生产模块）也用：静态，不用注入这个服务。mine 是一个产品已签批和待签批的资料，versionIds 是这个规格的配方版本和主规格对应的版本。 */
    public static List<String> missingIn(List<ComplianceDoc> mine, java.util.Collection<Long> versionIds) {
        List<String> out = new ArrayList<>();
        for (ComplianceDocType t : List.of(ComplianceDocType.SAFETY, ComplianceDocType.LABEL)) {
            if (versionIds.stream().noneMatch(v -> "OK".equals(state(mine, t, v)))) {
                out.add(t.getLabel());
            }
        }
        return out;
    }

    /** 某个配方版本的一类资料的状态（备案资料审核参考用）。 */
    @Transactional(readOnly = true)
    public String stateFor(Long fgItemId, Long versionId, ComplianceDocType type) {
        return state(docs.findByFgItemIdInAndStatusIn(List.of(fgItemId), List.of(ComplianceDocStatus.APPROVED, ComplianceDocStatus.PENDING)), type, versionId);
    }

    private void requireMain(Item fg) {
        if (fg.getMainItemId() != null) {
            throw new BizException(fg.getName() + " 是其他规格，资料和宣称请登记在主规格 " + lookup.item(fg.getMainItemId()).getName() + " 上，几个规格共用");
        }
    }

    @Transactional
    public DocView create(CreateReq req) {
        Item fg = lookup.item(req.fgItemId());
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        requireMain(fg);
        if (req.docDate().isAfter(time.today())) {
            throw new BizException("日期不能晚于今天");
        }
        // 默认对应当前生效版本；配方变更时可以先为草稿或待签批版本做评估
        FormulaVersion v = req.formulaVersionId() != null ? versions.findById(req.formulaVersionId()).filter(x -> x.getFgItemId().equals(fg.getId())).orElseThrow(() -> new BizException("配方版本不属于 " + fg.getName()))
                : versions.findFirstByFgItemIdAndStatus(fg.getId(), FormulaStatus.EFFECTIVE).orElseThrow(() -> new BizException(fg.getName() + " 还没有生效配方，请先录入配方"));
        ComplianceDoc d = new ComplianceDoc();
        d.setFgItemId(fg.getId());
        d.setFormulaVersionId(v.getId());
        d.setDocType(req.docType());
        d.setTitle(req.title().trim());
        EvidenceLines.Lines lines = evidenceLines.prepare(d, fg, req.evidence());
        // 逐项登记的宣称就是宣称内容，另写了的照写的
        d.setClaim(req.claim() != null && !req.claim().isBlank() ? req.claim().trim() : lines.evals().isEmpty() ? null : cut(lines.describe()));
        d.setEvaluator(req.evaluator().trim());
        d.setDocDate(req.docDate());
        d.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        if (req.docType() == ComplianceDocType.SAFETY) {
            applySafetyFields(d, req);
        }
        d.setDocNo(docNo.next("CD", time.today()));
        d.setStatus(ComplianceDocStatus.PENDING);
        d.setCreatedBy(currentUser.usernameOrSystem());
        d.setCreatedAt(time.now());
        docs.save(d);
        evidenceLines.save(d.getId(), lines);
        String content = lines.describe();
        audit.log("登记合规资料", d.getDocNo(), fg.getName() + " V" + v.getVersionNo() + "，" + req.docType().getLabel() + "：" + d.getTitle()
                + (content.isEmpty() ? "" : "（" + content + "）") + (d.getSharedFromId() == null ? "" : "，共用 " + docs.findById(d.getSharedFromId()).orElseThrow().getDocNo()));
        return views(List.of(d)).get(0);
    }

    private void applySafetyFields(ComplianceDoc d, CreateReq req) {
        if (req.assessorId() != null) {
            SafetyAssessor a = assessors.findById(req.assessorId()).orElseThrow(() -> BizException.notFound("安全评估人员"));
            if (!a.isActive()) {
                throw new BizException("安全评估人员 " + a.getName() + " 已停用，不能关联新的安全评估");
            }
            if (a.getValidUntil() != null && a.getValidUntil().isBefore(req.docDate())) {
                throw new BizException("安全评估人员 " + a.getName() + " 的资质有效期（" + a.getValidUntil() + "）早于报告日期");
            }
            d.setAssessorId(a.getId());
        }
        String sv = req.safetyVersion() == null || req.safetyVersion().isBlank() ? null : req.safetyVersion().trim().toUpperCase();
        if (sv != null && !"FULL".equals(sv) && !"SIMPLIFIED".equals(sv)) {
            throw new BizException("安全评估版本只能是 FULL（完整版）或 SIMPLIFIED（简化版）");
        }
        d.setSafetyVersion(sv);
        d.setPreservativeStatus(normCheckStatus(req.preservativeStatus(), "防腐挑战试验"));
        d.setPreservativeBasis(req.preservativeBasis() == null || req.preservativeBasis().isBlank() ? null : req.preservativeBasis().trim());
        d.setCompatibilityStatus(normCheckStatus(req.compatibilityStatus(), "包材相容性评估"));
        d.setCompatibilityBasis(req.compatibilityBasis() == null || req.compatibilityBasis().isBlank() ? null : req.compatibilityBasis().trim());
    }

    private static String normCheckStatus(String v, String label) {
        if (v == null || v.isBlank()) return null;
        String s = v.trim().toUpperCase();
        if (!"PASS".equals(s) && !"WAIVED".equals(s) && !"NA".equals(s)) {
            throw new BizException(label + "状态只能是 PASS（已通过）、WAIVED（豁免）或 NA");
        }
        return s;
    }

    @Transactional
    public DocView approve(Long id, ApproveReq req) {
        ComplianceDoc d = docs.lockById(id).orElseThrow(() -> BizException.notFound("合规资料"));
        requireStatus(d, ComplianceDocStatus.PENDING, "签批");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(d.getCreatedBy())) {
            throw new BizException("签批人不能是登记人");
        }
        if (!attachments.existsByOwnerTypeAndOwnerId(OwnerType.COMPLIANCE_DOC, id)) {
            throw new BizException("还没有上传" + d.getDocType().getLabel() + "的文件，不能签批。请先在这份资料的附件里上传");
        }
        if (d.getDocType() == ComplianceDocType.SAFETY) {
            requireSafetyApprovable(d);
        }
        evidenceLines.requireApprovable(d, lookup.item(d.getFgItemId()));
        d.setStatus(ComplianceDocStatus.APPROVED);
        d.setSignedBy(signer.getUsername());
        d.setSignedAt(time.now());
        docs.save(d);
        audit.log("签批合规资料", d.getDocNo(), lookup.item(d.getFgItemId()).getName() + "，" + d.getDocType().getLabel() + "：" + d.getTitle());
        return views(List.of(d)).get(0);
    }

    @Transactional
    public DocView reject(Long id, NoteReq req) {
        ComplianceDoc d = docs.lockById(id).orElseThrow(() -> BizException.notFound("合规资料"));
        requireStatus(d, ComplianceDocStatus.PENDING, "退回");
        d.setStatus(ComplianceDocStatus.REJECTED);
        d.setRejectNote(req.note().trim());
        docs.save(d);
        audit.log("退回合规资料", d.getDocNo(), d.getDocType().getLabel() + "：" + d.getTitle(), req.note().trim());
        return views(List.of(d)).get(0);
    }

    /** 已签批的资料出了问题（报告撤回、标签作废）时用。记录留着。 */
    @Transactional
    public DocView voidDoc(Long id, NoteReq req) {
        ComplianceDoc d = docs.lockById(id).orElseThrow(() -> BizException.notFound("合规资料"));
        if (d.getStatus() != ComplianceDocStatus.APPROVED && d.getStatus() != ComplianceDocStatus.PENDING) {
            throw new BizException("资料 " + d.getDocNo() + " 当前为" + d.getStatus().getLabel() + "，不能作废");
        }
        d.setStatus(ComplianceDocStatus.VOID);
        d.setVoidReason(req.note().trim());
        docs.save(d);
        audit.log("作废合规资料", d.getDocNo(), d.getDocType().getLabel() + "：" + d.getTitle(), req.note().trim());
        return views(List.of(d)).get(0);
    }

    /** 登记产品宣称哪些功效，整批换掉。先锁成品行，两个人同时改不会混在一起。 */
    @LocksFirst
    @Transactional
    public void saveClaims(Long fgItemId, ClaimsReq req) {
        Item fg = items.lockById(fgItemId).orElseThrow(() -> BizException.notFound("成品"));
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品");
        }
        requireMain(fg);
        if (req.claims().stream().map(ClaimReq::claim).distinct().count() != req.claims().size()) {
            throw new BizException("同一项功效只选一次");
        }
        String before = describe(claims.findByFgItemIdInOrderById(List.of(fgItemId)));
        List<ProductClaim> rows = new ArrayList<>();
        for (ClaimReq r : req.claims()) {
            String name = r.claim().getLabel();
            if (r.physicalOnly() && !EvidenceRule.PHYSICAL.contains(r.claim())) {
                throw new BizException(name + "不适用“仅具物理作用”");
            }
            if (r.hairOnly() && !EvidenceRule.HAIR.contains(r.claim())) {
                throw new BizException(name + "不适用“作用部位只有头发”");
            }
            if (EvidenceRule.NEEDS_DETAIL.contains(r.claim()) && (r.detail() == null || r.detail().isBlank())) {
                throw new BizException("请写明" + name + "的具体内容");
            }
            ProductClaim c = new ProductClaim();
            c.setFgItemId(fgItemId);
            c.setClaim(r.claim());
            c.setDetail(r.detail() == null || r.detail().isBlank() ? null : r.detail().trim());
            c.setPhysicalOnly(r.physicalOnly());
            c.setHairOnly(r.hairOnly());
            c.setCreatedBy(currentUser.usernameOrSystem());
            c.setCreatedAt(time.now());
            rows.add(c);
        }
        String after = describe(rows);
        if (after.equals(before)) {
            return;
        }
        claims.deleteByFgItemId(fgItemId);
        claims.saveAll(rows);
        audit.log("登记产品宣称", fg.getCode(), (before.isEmpty() ? "" : before + " → ") + after);
    }

    /** 宣称内容那一列最长 300 字。 */
    private static String cut(String s) {
        return s.length() <= 300 ? s : s.substring(0, 299) + "…";
    }

    private static String describe(List<ProductClaim> list) {
        return list.stream().map(c -> c.getClaim().getLabel() + (c.getDetail() == null ? "" : "（" + c.getDetail() + "）") + (c.isPhysicalOnly() ? "（仅物理作用）" : "")
                + (c.isHairOnly() ? "（仅头发）" : "")).collect(Collectors.joining("、"));
    }

    /** 功效宣称依据的摘要在指定网站公布了，登记一下。录错的可以重新登记，审计里有以前的。 */
    @LocksFirst
    @Transactional
    public DocView publishSummary(Long id, SummaryReq req) {
        ComplianceDoc d = docs.lockById(id).orElseThrow(() -> BizException.notFound("合规资料"));
        if (d.getDocType() != ComplianceDocType.EFFICACY) {
            throw new BizException("只有功效宣称依据要公布摘要");
        }
        requireStatus(d, ComplianceDocStatus.APPROVED, "登记摘要公布");
        if (req.publishedOn().isAfter(time.today())) {
            throw new BizException("公布日期不能晚于今天");
        }
        String before = d.getSummaryDate() == null ? "" : d.getSummaryDate() + " " + d.getSummaryRef() + " → ";
        d.setSummaryDate(req.publishedOn());
        d.setSummaryRef(req.ref().trim());
        d.setSummaryBy(currentUser.usernameOrSystem());
        docs.save(d);
        audit.log("登记功效依据摘要公布", d.getDocNo(), before + d.getSummaryDate() + " " + d.getSummaryRef());
        return views(List.of(d)).get(0);
    }

    /**
     * 全成分表草稿：配方里的原料按含量从高到低，含量不超过 0.1% 的排在后面。
     * 签批过组成的复配原料拆成各组分，几种原料里都有的成分合计（《化妆品注册备案资料管理规定》附 11 的“实际成分含量”）。
     * 只是草稿：没登记组成的复配原料拆不开，溶剂等配方外的成分也不在里面，要人工核对后才能上标签。
     */
    @Transactional(readOnly = true)
    public IngredientList ingredients(Long fgItemId) {
        Item fg = lookup.item(fgItemId);
        FormulaVersion v = versions.findFirstByFgItemIdAndStatus(fgItemId, FormulaStatus.EFFECTIVE).orElseThrow(() -> new BizException(fg.getName() + " 还没有生效配方"));
        Map<Long, Item> items = lookup.itemMap();
        List<Ingredient> lines = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        if (fg.getNetG() == null || fg.getNetG().signum() <= 0) {
            problems.add(fg.getName() + " 没有净含量，算不出含量，顺序不可靠");
        }
        List<FormulaLine> formula = formulaLines.findByVersionIdOrderByLineNo(v.getId());
        Map<Long, List<com.cosmetic.scm.master.RawMaterialCompositions.Composition>> composed = compositions.approved(formula.stream().map(FormulaLine::getItemId).toList());
        List<String> unknown = new ArrayList<>();
        for (FormulaLine l : formula) {
            Item m = items.get(l.getItemId());
            if (m.getItemType() != ItemType.RM) {
                continue;
            }
            BigDecimal grams = FormulaCompliance.toGrams(l.getQtyPer(), m.getUnit());
            BigDecimal pct = grams == null || fg.getNetG() == null || fg.getNetG().signum() <= 0 ? null : grams.multiply(BigDecimal.valueOf(100)).divide(fg.getNetG(), 4, RoundingMode.HALF_UP);
            if (pct == null && grams == null) {
                problems.add(m.getName() + " 的单位不是质量单位，算不出含量");
            }
            var mine = composed.getOrDefault(m.getId(), List.of());
            if (mine.isEmpty()) {
                unknown.add(m.getName());
            }
            // 若配方行指定了原料档案（rawProfileId），优先按指定档案展开；否则按最早签批的复配原料展开
            com.cosmetic.scm.master.RawMaterialCompositions.Composition designated = l.getRawProfileId() == null ? null
                    : mine.stream().filter(c -> c.profile().getId().equals(l.getRawProfileId())).findFirst().orElse(null);
            var compound = designated != null
                    ? (designated.profile().getKind() == com.cosmetic.scm.domain.RawMaterialKind.COMPOUND ? designated : null)
                    : mine.stream().filter(c -> c.profile().getKind() == com.cosmetic.scm.domain.RawMaterialKind.COMPOUND).findFirst().orElse(null);
            if (compound != null) {
                if (designated == null && mine.size() > 1) {
                    problems.add(m.getName() + " 有 " + mine.size() + " 份使用中的资料，这里按 " + compound.profile().getMakerName() + " 的组成展开");
                }
                for (var c : compound.components()) {
                    lines.add(new Ingredient(m.getCode(), c.getCnName(), c.getInciName(),
                            pct == null ? null : grams.multiply(c.getPct()).divide(fg.getNetG(), 6, RoundingMode.HALF_UP), m.getName()));
                }
                continue;
            }
            if (m.getInci() == null || m.getInci().isBlank()) {
                problems.add(m.getName() + " 没填 INCI 名称");
            }
            String displayName = m.getStdCnName() != null && !m.getStdCnName().isBlank() ? m.getStdCnName() : m.getName();
            lines.add(new Ingredient(m.getCode(), displayName, m.getInci(), pct, null));
        }
        lines = mergeSame(lines);
        lines.sort(Comparator.comparing(Ingredient::pct, Comparator.nullsLast(Comparator.reverseOrder())));
        BigDecimal total = lines.stream().map(Ingredient::pct).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(BigDecimal.valueOf(100)) < 0) {
            problems.add("配方里的原料合计 " + total.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%，其余（如水）没有录在配方里，不在这份清单中");
        }
        if (!unknown.isEmpty()) {
            problems.add("没有签批过组成的原料：" + String.join("、", unknown) + "。是复配原料的没有拆成单一成分，请核对");
        }
        String text = lines.stream().map(i -> i.pct() != null && i.pct().compareTo(LABEL_ORDER_LINE) <= 0 ? "（≤0.1%）" + i.itemName() : i.itemName()).collect(Collectors.joining("、"));
        return new IngredientList(fgItemId, fg.getName(), v.getVersionNo(), lines, text, problems);
    }

    /** INCI 相同的成分合成一行，含量相加；没填 INCI 的不合并。 */
    private static List<Ingredient> mergeSame(List<Ingredient> lines) {
        Map<String, Ingredient> out = new java.util.LinkedHashMap<>();
        for (Ingredient i : lines) {
            String inci = com.cosmetic.scm.master.RegulatoryService.key(i.inci());
            out.merge(inci.isEmpty() ? "#" + out.size() : inci, i, (a, b) -> new Ingredient(join(a.itemCode(), b.itemCode()), a.from() == null ? a.itemName() : b.itemName(), a.inci(),
                    a.pct() == null || b.pct() == null ? null : a.pct().add(b.pct()), join(a.from(), b.from())));
        }
        return new ArrayList<>(out.values());
    }

    private static String join(String a, String b) {
        return a == null ? b : b == null ? a : a + "、" + b;
    }

    private static void requireStatus(ComplianceDoc d, ComplianceDocStatus need, String action) {
        if (d.getStatus() != need) {
            throw new BizException("资料 " + d.getDocNo() + " 当前为" + d.getStatus().getLabel() + "，不能" + action);
        }
    }

    private List<DocView> views(List<ComplianceDoc> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Item> items = lookup.itemMap();
        Map<Long, Integer> versionNos = new HashMap<>();
        versions.findAllById(list.stream().map(ComplianceDoc::getFormulaVersionId).distinct().toList()).forEach(v -> versionNos.put(v.getId(), v.getVersionNo()));
        List<Long> ids = list.stream().map(ComplianceDoc::getId).toList();
        Map<Long, List<EvidenceLines.TestView>> tests = evidenceLines.testsOf(ids);
        Map<Long, List<EvidenceLines.EvalView>> evals = evidenceLines.evalsOf(ids);
        Map<Long, String> factories = evidenceLines.factoryNames(list);
        List<Long> assessorIds = list.stream().map(ComplianceDoc::getAssessorId).filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, String> assessorNames = assessorIds.isEmpty() ? Map.of() : assessors.findAllById(assessorIds).stream().collect(Collectors.toMap(SafetyAssessor::getId, SafetyAssessor::getName));
        boolean hidden = com.cosmetic.scm.security.FormulaAccess.hidden();
        return list.stream().map(d -> {
            Item i = items.get(d.getFgItemId());
            return new DocView(d.getId(), d.getDocNo(), d.getFgItemId(), i.getCode(), i.getName(), d.getFormulaVersionId(), versionNos.get(d.getFormulaVersionId()), d.getDocType(), d.getDocType().getLabel(),
                    d.getTitle(), d.getClaim(), d.getEvaluator(), d.getDocDate(), d.getNote(), d.getStatus(), d.getStatus().getLabel(), d.getRejectNote(), d.getVoidReason(), d.getSignedBy(), d.getSignedAt(), d.getCreatedBy(), d.getCreatedAt(),
                    factories.get(d.getFactoryId()), d.getSampleLot(), tests.getOrDefault(d.getId(), List.of()), evals.getOrDefault(d.getId(), List.of()),
                    d.getSharedFromId(), hidden ? null : d.getShareNote(), d.getSummaryDate(), d.getSummaryRef(),
                    d.getAssessorId(), d.getAssessorId() == null ? null : assessorNames.get(d.getAssessorId()), d.getSafetyVersion(),
                    d.getPreservativeStatus(), d.getPreservativeBasis(), d.getCompatibilityStatus(), d.getCompatibilityBasis());
        }).toList();
    }

    private void requireSafetyApprovable(ComplianceDoc d) {
        if (d.getAssessorId() != null) {
            SafetyAssessor a = assessors.findById(d.getAssessorId()).orElseThrow(() -> BizException.notFound("安全评估人员"));
            if (!a.isActive()) {
                throw new BizException("安全评估人员 " + a.getName() + " 已停用，不能签批");
            }
            if (a.getValidUntil() != null && a.getValidUntil().isBefore(time.today())) {
                throw new BizException("安全评估人员 " + a.getName() + " 资质已过期（" + a.getValidUntil() + "），请先更新资质");
            }
        }
        if ("FULL".equals(d.getSafetyVersion())) {
            if (d.getPreservativeStatus() == null || ("WAIVED".equals(d.getPreservativeStatus()) && (d.getPreservativeBasis() == null || d.getPreservativeBasis().isBlank()))) {
                throw new BizException("完整版安全评估须填写防腐挑战试验结论（通过，或豁免并写明依据）");
            }
            if (d.getCompatibilityStatus() == null || ("WAIVED".equals(d.getCompatibilityStatus()) && (d.getCompatibilityBasis() == null || d.getCompatibilityBasis().isBlank()))) {
                throw new BizException("完整版安全评估须填写包材相容性评估结论（通过，或豁免并写明依据）");
            }
        }
    }
}
