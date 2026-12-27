package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ComplianceDocType;
import com.cosmetic.scm.domain.FilingApplyKind;
import com.cosmetic.scm.domain.FilingCancelKind;
import com.cosmetic.scm.domain.FilingChangeItem;
import com.cosmetic.scm.domain.FilingReviewItem;
import com.cosmetic.scm.domain.FilingReviewSubject;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.domain.StandardStatus;
import com.cosmetic.scm.domain.rules.RenewalRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.quality.QualitySpecRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 备案 / 注册登记。资料先由质量安全负责人逐项审核（主体责任规定第十六条），通过后才能登记提交；完成时把编号写到物料上（上市放行检查的就是它）；
 * 特殊化妆品注册证有有效期，到期后不能再上市放行。
 */
@Service
@RequiredArgsConstructor
public class FilingService {

    private final com.cosmetic.scm.common.PlmPolicies policies;

    /** 注册证到期前多少天开始提醒。 */
    public static final int EXPIRY_WARN_DAYS = 180;

    private final ProductFilingRepository filings;
    private final FormulaVersionRepository versions;
    private final FormulaService formulas;
    private final ItemRepository items;
    private final FormulaLineRepository lines;
    private final FilingReviews reviews;
    private final ComplianceService compliance;
    private final QualitySpecRepository specs;
    private final AttachmentRepository attachments;
    private final SignatureService signature;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final FilingContents contents;
    private final ProductEvidence evidence;
    private final ProductStandards productStandards;
    private final ProductStandardRepository standardRepo;
    private final MfgOrderRepository orders;
    private final WorkdayCalendarService workdayCalendar;

    private static final Set<FilingStatus> OPEN = Arrays.stream(FilingStatus.values()).filter(FilingStatus::isOpen).collect(Collectors.toUnmodifiableSet());

    public record FilingReq(@NotNull(message = "请选择成品") Long fgItemId,
                            @NotNull FilingType filingType,
                            @NotNull(message = "请选择申请类别") FilingApplyKind applyKind,
                            Long formulaVersionId,
                            @Size(max = 300) String note,
                            @Valid @Size(max = 10) List<FilingContents.ChangeReq> changes,
                            @Size(max = 20, message = "生产企业最多选 20 家") List<Long> factoryIds,
                            @Size(max = 120) String domesticAgent,
                            @Size(max = 120) String overseasGmpRef) {
        public FilingReq(Long fgItemId, FilingType filingType, FilingApplyKind applyKind, Long formulaVersionId,
                         String note, List<FilingContents.ChangeReq> changes, List<Long> factoryIds) {
            this(fgItemId, filingType, applyKind, formulaVersionId, note, changes, factoryIds, null, null);
        }
    }

    /** 退回整改时改内容；留空的不改。 */
    public record ContentReq(@Valid @Size(max = 10) List<FilingContents.ChangeReq> changes,
                             @Size(max = 20, message = "生产企业最多选 20 家") List<Long> factoryIds) {
    }

    public record FactoriesReq(@NotEmpty(message = "请选择注册备案填报的生产企业") @Size(max = 20, message = "生产企业最多选 20 家") List<Long> factoryIds,
                               @NotBlank(message = "请写明依据，例如按哪份备案凭证核对") @Size(max = 300) String reason,
                               @NotBlank(message = "请输入签批密码") String password) {
    }

    public record StandardReq(@NotNull(message = "请选择产品执行的标准的版本") Long standardId,
                              @NotBlank(message = "请写明依据，例如按哪份备案资料核对") @Size(max = 300) String reason,
                              @NotBlank(message = "请输入签批密码") String password) {
    }

    public record CancelReq(@NotNull(message = "请选择注销原因") FilingCancelKind kind,
                            @NotNull(message = "请选择注销日期") LocalDate cancelledOn,
                            @NotBlank(message = "请写明注销情况") @Size(max = 300) String reason,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 注册证延续的申请期限。renewing：延续已在办；text 是一句话说明。 */
    public record RenewalView(RenewalRule.State state, LocalDate opensOn, LocalDate closesOn, boolean renewing, String text) {
    }

    public record ResubmitReq(@NotBlank(message = "请写明整改情况") @Size(max = 500) String fixNote) {
    }

    public record SubmitReq(@NotNull(message = "请选择提交日期") LocalDate submittedDate) {
    }

    /** 审核时系统里能查到的情况，只供参考，不替代审核人判断。 */
    public record ReviewFact(FilingReviewItem item, String itemLabel, boolean ok, String detail) {
    }

    public record CompleteReq(@NotBlank(message = "请填写备案或注册编号") @Size(max = 60) String filingNo,
                              @NotNull(message = "请选择完成日期") LocalDate filedDate,
                              LocalDate expiryDate) {
    }

    public record DatesReq(@NotNull(message = "请选择类型") FilingType filingType,
                           @NotNull(message = "请选择完成日期") LocalDate filedDate,
                           LocalDate expiryDate) {
    }

    public record WithdrawReq(@NotBlank(message = "请填写撤回原因") @Size(max = 300) String reason) {
    }

    public record FilingView(Long id, Long fgItemId, String fgCode, String fgName, Long formulaVersionId, Integer versionNo,
                             FilingType filingType, String filingTypeLabel, String filingNo, FilingStatus status,
                             String statusLabel, LocalDate submittedDate, LocalDate filedDate, LocalDate expiryDate,
                             Long expiryDaysLeft, String note, String createdBy, LocalDateTime createdAt,
                             FilingApplyKind applyKind, String applyKindLabel, String preparedBy, String reviewedBy, LocalDateTime reviewedAt,
                             boolean dateNeeded, List<FilingContents.ChangeView> changes, List<FilingContents.FactoryView> factories, boolean current,
                             RenewalView renewal, LocalDate cancelledOn, String cancelKindLabel, String cancelReason, String cancelledBy,
                             Long standardId, Integer standardVersionNo, String domesticAgent, String overseasGmpRef) {
    }

    @Transactional(readOnly = true)
    public List<FilingView> list() {
        return views(filings.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<FilingView> listByItem(Long fgItemId) {
        return views(filings.findByFgItemIdOrderByIdDesc(fgItemId));
    }

    @Transactional(readOnly = true)
    public List<FilingView> listAll() {
        return views(filings.findAll(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id")));
    }

    /** 现行的、有有效期、将在提醒窗口内到期（含已过期）的注册证；延续以后旧的那条不再提醒。 */
    @Transactional(readOnly = true)
    public List<FilingView> expiring() {
        LocalDate limit = time.today().plusDays(EXPIRY_WARN_DAYS);
        Set<Long> specs = items.findByMainItemIdIsNotNull().stream().map(Item::getId).collect(Collectors.toSet());
        return views(filings.findByStatus(FilingStatus.FILED).stream()
                .filter(f -> !specs.contains(f.getFgItemId()) && f.getExpiryDate() != null && !f.getExpiryDate().isAfter(limit)).toList()).stream().filter(FilingView::current).toList();
    }

    /** 送审。先锁成品行：现行的是哪一条、有没有另一条在改生产企业，都要在锁里判断，和注销、登记完成互斥。 */
    @LocksFirst
    @Transactional
    public FilingView create(FilingReq req) {
        Item fg = items.lockById(req.fgItemId()).orElseThrow(() -> BizException.notFound("成品"));
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品，不需要备案");
        }
        if (fg.getMainItemId() != null) {
            throw new BizException(fg.getName() + " 是其他规格，备案请在主规格 " + lookup.item(fg.getMainItemId()).getName() + " 上办理，几个规格共用");
        }
        if (req.formulaVersionId() != null) {
            FormulaVersion v = versions.findById(req.formulaVersionId()).orElseThrow(() -> BizException.notFound("配方版本"));
            if (v.getStatus() == FormulaStatus.DISCARDED) {
                throw new BizException("不能按已作废的配方办理备案");
            }
            if (!v.getFgItemId().equals(fg.getId())) {
                throw new BizException("V" + v.getVersionNo() + " 不是 " + fg.getName() + " 的配方版本");
            }
            if (req.applyKind() != FilingApplyKind.INITIAL && formulas.requiresRefiling(v)
                    && (req.applyKind() != FilingApplyKind.CHANGE || req.changes() == null
                    || req.changes().stream().noneMatch(c -> c.item() == FilingChangeItem.FORMULA))) {
                throw new BizException("原料发生变化，请办理首次注册备案或包含配方的变更");
            }
        }
        ProductFiling base = currentOf(fg.getId());
        if (req.applyKind() != FilingApplyKind.INITIAL) {
            requireBase(fg, req, base);
        }
        List<FilingContents.ChangeReq> changes = req.changes() == null ? List.of() : req.changes();
        requireContent(req.applyKind(), changes, req.factoryIds());
        if (changesFactory(changes) && filings.findByFgItemIdInAndStatusIn(List.of(fg.getId()), OPEN).stream()
                .anyMatch(o -> contents.changesFactory(o.getId()))) {
            throw new BizException(fg.getName() + " 还有一条变更生产企业的登记在办，请先办完或撤回，否则后完成的会盖掉先完成的");
        }
        ProductFiling f = new ProductFiling();
        f.setFgItemId(fg.getId());
        f.setFormulaVersionId(req.formulaVersionId());
        f.setFilingType(req.filingType());
        f.setApplyKind(req.applyKind());
        f.setStatus(FilingStatus.REVIEWING);
        f.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        f.setDomesticAgent(req.domesticAgent() == null || req.domesticAgent().isBlank() ? null : req.domesticAgent().trim());
        f.setOverseasGmpRef(req.overseasGmpRef() == null || req.overseasGmpRef().isBlank() ? null : req.overseasGmpRef().trim());
        f.setCreatedBy(currentUser.usernameOrSystem());
        f.setPreparedBy(f.getCreatedBy());
        f.setCreatedAt(time.now());
        filings.save(f);
        String content = saveContent(f.getId(), changes, req.factoryIds());
        audit.log("备案资料送审", fg.getCode(), req.filingType().getLabel() + "（" + req.applyKind().getLabel() + "）" + content, f.getNote());
        return toView(f);
    }

    /** 变更、延续要有现行的注册备案，类型一致；延续只有特殊化妆品注册证才有。 */
    private static void requireBase(Item fg, FilingReq req, ProductFiling base) {
        if (base == null) {
            throw new BizException(fg.getName() + " 没有已完成的注册备案，不能申请" + req.applyKind().getLabel()
                    + "。没办过的选“首次”；上线前办好的，先在主数据里填上备案编号");
        }
        if (req.applyKind() == FilingApplyKind.RENEWAL && req.filingType() != FilingType.SPECIAL) {
            throw new BizException("只有特殊化妆品注册证要延续，普通化妆品备案按年度报告");
        }
        // 主数据带出来的记录类型一律是普通化妆品，补登日期时才核对过
        boolean special = ProductRegistrations.isSpecial(base);
        if (base.getFiledDate() != null && special != (req.filingType() == FilingType.SPECIAL)) {
            throw new BizException(fg.getName() + " 现行的是" + base.getFilingType().getLabel() + " " + base.getFilingNo() + "，类型要一致；改成另一类的请选“首次”");
        }
    }

    /** 首次要填生产企业，变更要填事项，改生产企业的要填变更后的全部生产企业。 */
    private static void requireContent(FilingApplyKind kind, List<FilingContents.ChangeReq> changes, List<Long> factoryIds) {
        boolean hasFactories = factoryIds != null && !factoryIds.isEmpty();
        if (kind != FilingApplyKind.CHANGE && !changes.isEmpty()) {
            throw new BizException("只有申请变更才填变更事项");
        }
        if (kind == FilingApplyKind.CHANGE && changes.isEmpty()) {
            throw new BizException("请选择这次变更哪些事项");
        }
        if (!hasFactories && (kind == FilingApplyKind.INITIAL || changesFactory(changes))) {
            throw new BizException(kind == FilingApplyKind.INITIAL ? "请选择注册备案填报的生产企业" : "请选择变更后的全部生产企业，不只是新增的");
        }
        if (hasFactories && kind != FilingApplyKind.INITIAL && !changesFactory(changes)) {
            throw new BizException("要改生产企业的，请在变更事项里选“" + FilingChangeItem.FACTORY.getLabel() + "”");
        }
    }

    private static boolean changesFactory(List<FilingContents.ChangeReq> changes) {
        return changes.stream().anyMatch(c -> c.item() == FilingChangeItem.FACTORY);
    }

    private String saveContent(Long id, List<FilingContents.ChangeReq> changes, List<Long> factoryIds) {
        String out = "";
        if (!changes.isEmpty()) {
            contents.saveChanges(id, changes);
            out = "，变更事项：" + changes.stream().map(c -> c.item().getLabel()).collect(Collectors.joining("、"));
        }
        if (factoryIds != null && !factoryIds.isEmpty()) {
            out += "，生产企业：" + contents.saveFactories(id, factoryIds);
        }
        return out;
    }

    private ProductFiling currentOf(Long fgItemId) {
        return ProductRegistrations.current(filings.findByFgItemIdAndStatusOrderByIdDesc(fgItemId, FilingStatus.FILED)).orElse(null);
    }

    /** 退回整改的，改变更事项和生产企业。审核通过后要改的先重新送审再由审核人退回，免得审过的和提交的不一样。 */
    @LocksFirst
    @Transactional
    public FilingView updateContent(Long id, ContentReq req) {
        ProductFiling f = require(id);
        requireStatus(f, FilingStatus.REJECTED, "修改内容");
        if (f.getApplyKind() == null) {
            throw new BizException("这条登记没有申请类别，请撤回后重新送审");
        }
        List<FilingContents.ChangeReq> changes = req.changes() == null ? List.of() : req.changes();
        requireContent(f.getApplyKind(), changes, req.factoryIds());
        if (changesFactory(changes) && !contents.changesFactory(id) && filings.findByFgItemIdInAndStatusIn(List.of(f.getFgItemId()), OPEN).stream()
                .anyMatch(o -> !o.getId().equals(id) && contents.changesFactory(o.getId()))) {
            throw new BizException("这个成品还有一条变更生产企业的登记在办，请先办完或撤回");
        }
        contents.clearFactories(id);
        String content = saveContent(id, changes, req.factoryIds());
        audit.log("修改备案内容", lookup.item(f.getFgItemId()).getCode(), f.getFilingType().getLabel() + "（" + f.getApplyKind().getLabel() + "）" + content);
        return toView(f);
    }

    /** 照备案凭证补登或更正现行这条填报的生产企业（上线前办好的、登记错的）。真的换了生产企业要走变更。 */
    @LocksFirst
    @Transactional
    public FilingView declareFactories(Long id, FactoriesReq req) {
        ProductFiling f = require(id);
        ProductFiling now = currentOf(f.getFgItemId());
        if (now == null || !now.getId().equals(id)) {
            throw new BizException("只能登记现行这条注册备案的生产企业");
        }
        AppUser signer = signature.verify(req.password());
        String before = contents.factoryNames(id);
        String after = contents.saveFactories(id, req.factoryIds());
        audit.log(before.isEmpty() ? "补登备案生产企业" : "更正备案生产企业", lookup.item(f.getFgItemId()).getCode(),
                f.getFilingNo() + "，" + (before.isEmpty() ? "" : before + " → ") + after + "，签批人 " + signer.getUsername(), req.reason().trim());
        return toView(f);
    }

    /** 登记或更正现行这条填报的是哪一版产品执行的标准（V85 以前办好的、登记错的）。标准真的改了要走变更。 */
    @LocksFirst
    @Transactional
    public FilingView declareStandard(Long id, StandardReq req) {
        ProductFiling f = require(id);
        ProductFiling now = currentOf(f.getFgItemId());
        if (now == null || !now.getId().equals(id)) {
            throw new BizException("只能登记现行这条注册备案的执行标准");
        }
        AppUser signer = signature.verify(req.password());
        ProductStandard s = standardRepo.findById(req.standardId()).filter(x -> x.getFgItemId().equals(f.getFgItemId()))
                .orElseThrow(() -> new BizException("这一版执行的标准不属于这个产品"));
        if (s.getStatus() != StandardStatus.APPROVED) {
            throw new BizException("第 " + s.getVersionNo() + " 版" + s.getStatus().getLabel() + "，只能选已签批的版本");
        }
        String before = f.getStandardId() == null ? null : "第 " + standardRepo.findById(f.getStandardId()).orElseThrow().getVersionNo() + " 版 → ";
        f.setStandardId(s.getId());
        filings.save(f);
        audit.log(before == null ? "登记备案的执行标准" : "更正备案的执行标准", lookup.item(f.getFgItemId()).getCode(),
                f.getFilingNo() + "，" + (before == null ? "" : before) + "第 " + s.getVersionNo() + " 版，签批人 " + signer.getUsername(), req.reason().trim());
        return toView(f);
    }

    /**
     * 注销：不再生产、要重新办理，或者被监管部门撤销、取消。以前完成的几条一起结束，之后不能下单、发料和上市放行。
     * 物料上的编号保留，已经上市的批次、销售记录还要用。先锁成品行，和送审、登记完成互斥。
     */
    @LocksFirst
    @Transactional
    public FilingView cancel(Long fgItemId, CancelReq req) {
        Item fg = items.lockById(fgItemId).orElseThrow(() -> BizException.notFound("成品"));
        AppUser signer = signature.verify(req.password());
        ProductFiling now = currentOf(fgItemId);
        if (now == null) {
            throw new BizException(fg.getName() + " 没有现行的注册备案");
        }
        if (req.cancelledOn().isAfter(time.today())) {
            throw new BizException("注销日期不能晚于今天");
        }
        if (now.getFiledDate() != null && req.cancelledOn().isBefore(now.getFiledDate())) {
            throw new BizException("注销日期不能早于这条注册备案的完成日期 " + now.getFiledDate());
        }
        if (filings.findByFgItemIdInAndStatusIn(List.of(fgItemId), OPEN).stream().anyMatch(o -> o.getApplyKind() != FilingApplyKind.INITIAL)) {
            throw new BizException(fg.getName() + " 还有变更或延续在办，请先撤回再注销");
        }
        List<Long> product = new ArrayList<>(items.findSpecIds(fgItemId));
        product.add(fgItemId);
        if (req.kind() == FilingCancelKind.VOLUNTARY) {
            List<String> open = orders.findByProductIdInAndStatusInOrderByIdAsc(product, List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream().map(MfgOrder::getMoNo).toList();
            if (!open.isEmpty()) {
                throw new BizException("还有没完工的生产单 " + String.join("、", open) + "，不能按不再生产注销。请先完工或取消");
            }
        }
        // 其他规格关联前自己登记过的是同一个编号，也一起结束，否则解除关联后又成了有效的
        for (Long id : filings.findByFgItemIdInAndStatus(product, FilingStatus.FILED).stream().map(ProductFiling::getId).sorted().toList()) {
            ProductFiling f = require(id);
            f.setStatus(FilingStatus.CANCELLED);
            f.setCancelledOn(req.cancelledOn());
            f.setCancelKind(req.kind());
            f.setCancelReason(req.reason().trim());
            f.setCancelledBy(signer.getUsername());
            filings.save(f);
        }
        audit.log("注销注册备案", fg.getCode(), now.getFilingType().getLabel() + " " + now.getFilingNo() + "，" + req.kind().getLabel() + "，" + req.cancelledOn()
                + "，签批人 " + signer.getUsername(), req.reason().trim());
        return toView(now);
    }

    /** 质量安全负责人逐项审核。有一项要整改就退回，整改后重新送审；没审核通过不能登记提交。没上传资料的不能通过，退回不受限制。 */
    @LocksFirst
    @Transactional
    public FilingView review(Long id, FilingReviews.ReviewReq req) {
        ProductFiling f = require(id);
        requireStatus(f, FilingStatus.REVIEWING, "审核");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(f.getPreparedBy()) || signer.getUsername().equals(f.getCreatedBy())) {
            throw new BizException("审核人不能是登记或送审的人");
        }
        LocalDateTime now = time.now();
        FilingReview r = reviews.record(FilingReviewSubject.FILING, id, req, signer.getUsername(), now);
        if (r.isPassed() && !attachments.existsByOwnerTypeAndOwnerId(OwnerType.PRODUCT_FILING, id)) {
            throw new BizException("还没有上传备案资料，不能审核通过。请先在这条备案的附件里上传资料");
        }
        if (r.isPassed()) requireFacts(id);
        if (r.isPassed() && f.getFormulaVersionId() != null) {
            requireFormulaScope(f, versions.findById(f.getFormulaVersionId()).orElseThrow(() -> BizException.notFound("配方版本")));
        }
        f.setStatus(r.isPassed() ? FilingStatus.APPROVED : FilingStatus.REJECTED);
        f.setReviewedBy(r.isPassed() ? signer.getUsername() : null);
        f.setReviewedAt(r.isPassed() ? now : null);
        f.setReviewedFormula(r.isPassed() ? formulaHash(f) : null);
        f.setStandardId(r.isPassed() && submitsStandard(f) ? latestStandard(f.getFgItemId()).map(ProductStandard::getId).orElse(null) : null);
        filings.save(f);
        audit.log(r.isPassed() ? "备案资料审核通过" : "备案资料要整改", lookup.item(f.getFgItemId()).getCode(),
                f.getFilingType().getLabel() + "，第 " + r.getRoundNo() + " 轮" + (r.isPassed() ? "" : "，" + FilingReviews.problems(req)), r.getConclusion());
        return toView(f);
    }

    @LocksFirst
    @Transactional
    public FilingView resubmit(Long id, ResubmitReq req) {
        ProductFiling f = require(id);
        requireStatus(f, FilingStatus.REJECTED, "重新送审");
        String me = currentUser.usernameOrSystem();
        reviews.fixed(FilingReviewSubject.FILING, id, req.fixNote(), me, time.now());
        toReview(f, me);
        audit.log("备案资料整改后送审", lookup.item(f.getFgItemId()).getCode(), f.getFilingType().getLabel(), req.fixNote().trim());
        return toView(f);
    }

    /** 审核通过后资料又有变动：退回重新审核。 */
    @LocksFirst
    @Transactional
    public FilingView reopen(Long id, WithdrawReq req) {
        ProductFiling f = require(id);
        requireStatus(f, FilingStatus.APPROVED, "重新送审");
        toReview(f, currentUser.usernameOrSystem());
        audit.log("备案资料重新送审", lookup.item(f.getFgItemId()).getCode(), f.getFilingType().getLabel(), req.reason().trim());
        return toView(f);
    }

    /** 首次，以及改执行的标准、改配方的变更，资料里要带执行的标准；其他的完成时沿用现行的。 */
    private boolean submitsStandard(ProductFiling f) {
        return f.getApplyKind() == null || f.getApplyKind() == FilingApplyKind.INITIAL
                || contents.changesOf(List.of(f.getId())).getOrDefault(f.getId(), List.of()).stream()
                .anyMatch(c -> c.item() == FilingChangeItem.STANDARD || c.item() == FilingChangeItem.FORMULA);
    }

    private java.util.Optional<ProductStandard> latestStandard(Long fgItemId) {
        return standardRepo.findFirstByFgItemIdAndStatusOrderByVersionNoDesc(fgItemId, StandardStatus.APPROVED);
    }

    private void toReview(ProductFiling f, String by) {
        f.setStatus(FilingStatus.REVIEWING);
        f.setPreparedBy(by);
        f.setReviewedBy(null);
        f.setReviewedAt(null);
        f.setReviewedFormula(null);
        f.setStandardId(null);
        filings.save(f);
    }

    /** 登记已向药监部门提交。日期不能早于审核通过那天；审核后配方又改过的要重新审核。 */
    @LocksFirst
    @Transactional
    public FilingView submit(Long id, SubmitReq req) {
        ProductFiling f = require(id);
        if (f.getStatus() == FilingStatus.REVIEWING || f.getStatus() == FilingStatus.REJECTED) {
            throw new BizException("备案资料" + f.getStatus().getLabel() + "，质量安全负责人审核通过后才能提交");
        }
        requireStatus(f, FilingStatus.APPROVED, "登记提交");
        if (req.submittedDate().isAfter(time.today())) {
            throw new BizException("提交日期不能晚于今天");
        }
        if (req.submittedDate().isBefore(f.getReviewedAt().toLocalDate())) {
            throw new BizException("提交日期不能早于审核通过的日期 " + f.getReviewedAt().toLocalDate());
        }
        if (f.getFormulaVersionId() != null) {
            FormulaVersion v = versions.lockById(f.getFormulaVersionId()).orElseThrow(() -> BizException.notFound("配方版本"));
            requireFormulaScope(f, v);
            if (!Objects.equals(f.getReviewedFormula(), formulaHash(f))) {
                throw new BizException("审核通过后配方 V" + v.getVersionNo() + " 又改过，请重新送审");
            }
        }
        requireFacts(id);
        f.setSubmittedDate(req.submittedDate());
        f.setStatus(FilingStatus.SUBMITTED);
        filings.save(f);
        audit.log("提交备案", lookup.item(f.getFgItemId()).getCode(), f.getFilingType().getLabel() + "，" + req.submittedDate() + " 提交，审核人 " + f.getReviewedBy());
        return toView(f);
    }

    @Transactional(readOnly = true)
    public List<FilingReviews.ReviewView> reviewsOf(Long id) {
        return reviews.of(FilingReviewSubject.FILING, id);
    }

    @Transactional(readOnly = true)
    public List<FilingView> byStatus(FilingStatus status) {
        return views(filings.findByStatusOrderById(status));
    }

    /** 审核参考：配方、合规资料、质量标准在系统里的状态。检验报告和功效依据按这条备案的配方版本、填报的生产企业判断。 */
    @Transactional(readOnly = true)
    public List<ReviewFact> facts(Long id) {
        ProductFiling f = filings.findById(id).orElseThrow(() -> BizException.notFound("备案记录"));
        Item fg = lookup.item(f.getFgItemId());
        FormulaVersion v = f.getFormulaVersionId() != null ? versions.findById(f.getFormulaVersionId()).orElse(null)
                : versions.findFirstByFgItemIdAndStatus(fg.getId(), FormulaStatus.EFFECTIVE).orElse(null);
        List<ReviewFact> out = new ArrayList<>();
        out.add(fact(FilingReviewItem.NAME, true, fg.getName() + "（" + fg.getCode() + "）"));
        out.add(v == null ? fact(FilingReviewItem.FORMULA, false, "还没有配方")
                : fact(FilingReviewItem.FORMULA, v.getStatus() != FormulaStatus.DRAFT && v.getStatus() != FormulaStatus.DISCARDED,
                        "V" + v.getVersionNo() + " " + v.getStatus().getLabel()));
        var spec = specs.findFirstByItemIdAndStatus(fg.getId(), SpecStatus.EFFECTIVE);
        out.add(standardFact(f, fg, v, spec.map(x -> "质量标准第 " + x.getVersionNo() + " 版生效").orElse(null)));
        out.add(doc(FilingReviewItem.LABEL, fg, v, ComplianceDocType.LABEL));
        ProductEvidence.Row ev = v == null ? null : evidence.forFiling(fg, v, f);
        out.add(evidenceFact(FilingReviewItem.TEST_REPORT, ev, true, "检验报告都已签批"));
        out.add(doc(FilingReviewItem.SAFETY, fg, v, ComplianceDocType.SAFETY));
        out.add(evidenceFact(FilingReviewItem.EFFICACY, ev, false, "宣称的功效都有已签批的依据，或者免于评价"));
        return out;
    }

    /** 产品执行的标准：看这条备案记下的那一版，还没审核通过的看最近签批的一版。 */
    private void requireFacts(Long id) {
        if (!policies.enabled("FILING_REQUIRE_FACTS")) return;
        String missing = facts(id).stream().filter(f -> !f.ok()).map(ReviewFact::itemLabel).collect(Collectors.joining("、"));
        if (!missing.isEmpty()) throw new BizException("备案资料未齐：" + missing);
    }

    private ReviewFact standardFact(ProductFiling f, Item fg, FormulaVersion v, String spec) {
        String quality = "；" + (spec == null ? "没有生效的质量标准" : spec);
        ProductStandard s = f.getStandardId() != null ? standardRepo.findById(f.getStandardId()).orElseThrow() : latestStandard(fg.getId()).orElse(null);
        if (s == null || v == null) {
            return fact(FilingReviewItem.STANDARD, false, (s == null ? "没有已签批的产品执行的标准" : "还没有配方") + quality);
        }
        List<String> problems = new ArrayList<>(productStandards.forFiling(fg, v, s));
        ProductFiling base = currentOf(fg.getId());
        if (f.getStatus().isOpen() && base != null && s.getId().equals(base.getStandardId())
                && contents.changesOf(List.of(f.getId())).getOrDefault(f.getId(), List.of()).stream().anyMatch(c -> c.item() == FilingChangeItem.STANDARD)) {
            problems.add("申请变更执行的标准，但还没有签批新的一版");
        }
        return fact(FilingReviewItem.STANDARD, problems.isEmpty() && spec != null,
                "执行的标准第 " + s.getVersionNo() + " 版已签批" + (problems.isEmpty() ? "" : "，" + String.join("，", problems)) + quality);
    }

    private ReviewFact doc(FilingReviewItem item, Item fg, FormulaVersion v, ComplianceDocType type) {
        String state = v == null ? "MISSING" : compliance.stateFor(fg.getId(), v.getId(), type);
        return fact(item, "OK".equals(state), type.getLabel() + switch (state) {
            case "OK" -> "已签批";
            case "PENDING" -> "待签批";
            case "STALE" -> "只有旧配方版本的";
            default -> "没有登记";
        });
    }

    private static ReviewFact evidenceFact(FilingReviewItem item, ProductEvidence.Row ev, boolean test, String good) {
        String problem = ev == null ? "还没有配方" : ev.problem(test);
        return fact(item, problem == null, problem == null ? good : problem);
    }

    private static ReviewFact fact(FilingReviewItem item, boolean ok, String detail) {
        return new ReviewFact(item, item.getLabel(), ok, detail);
    }

    private void requireFormulaScope(ProductFiling f, FormulaVersion v) {
        if (v.getStatus() == FormulaStatus.DISCARDED) {
            throw new BizException("配方 V" + v.getVersionNo() + " 已作废，请撤回这条备案");
        }
        if (!contents.coversFormula(f) && formulas.requiresRefiling(v)) {
            throw new BizException("原料发生变化，请办理首次注册备案或包含配方的变更");
        }
    }

    private String formulaHash(ProductFiling f) {
        return f.getFormulaVersionId() == null ? null : FormulaDigest.of(lines.findByVersionIdOrderByLineNo(f.getFormulaVersionId()));
    }

    private static void requireStatus(ProductFiling f, FilingStatus need, String action) {
        if (f.getStatus() != need) {
            throw new BizException("这条备案当前为" + f.getStatus().getLabel() + "，不能" + action);
        }
    }

    /**
     * 先锁成品再锁备案，和注销的顺序一致，反过来会互相等锁。成品 id 只能查那一列，不能先把备案读进来。
     * 锁住成品以后，和注销、同一成品另一条的登记完成互斥，再看现行的是哪一条。
     */
    @Transactional
    public FilingView complete(Long id, CompleteReq req) {
        List<Long> specIds = items.lockProduct(filings.findFgItemIdById(id).orElseThrow(() -> BizException.notFound("备案记录")));
        ProductFiling f = require(id);
        Item fg = lookup.item(f.getFgItemId());
        if (f.getStatus() != FilingStatus.SUBMITTED) {
            throw new BizException("这条备案当前为" + f.getStatus().getLabel() + "，不能登记完成");
        }
        if (f.getFormulaVersionId() != null) {
            FormulaVersion v = versions.findById(f.getFormulaVersionId()).orElseThrow(() -> BizException.notFound("配方版本"));
            requireFormulaScope(f, v);
        }
        if (f.getFormulaVersionId() != null && !FormulaDigest.matches(f, lines.findByVersionIdOrderByLineNo(f.getFormulaVersionId()))) {
            throw new BizException("提交备案后配方又改过，和审核通过的资料不一致。请撤回这条备案，按现在的配方重新送审和提交");
        }
        LocalDate expiry = req.expiryDate();
        ProductFiling base = currentOf(fg.getId());
        if (f.getApplyKind() == FilingApplyKind.CHANGE || f.getApplyKind() == FilingApplyKind.RENEWAL) {
            if (base == null) {
                throw new BizException(fg.getName() + " 原来的注册备案已经注销，" + f.getApplyKind().getLabel() + "不能登记完成，请撤回");
            }
            if (base.getFiledDate() != null && req.filedDate().isBefore(base.getFiledDate())) {
                throw new BizException("完成日期不能早于现行这条的完成日期 " + base.getFiledDate());
            }
            if (f.getApplyKind() == FilingApplyKind.CHANGE && base.getExpiryDate() != null) {
                expiry = base.getExpiryDate();  // 变更不改变注册证的有效期
            } else if (f.getApplyKind() == FilingApplyKind.RENEWAL && base.getExpiryDate() != null && expiry != null && !expiry.isAfter(base.getExpiryDate())) {
                throw new BizException("延续后的有效期要晚于原来的 " + base.getExpiryDate());
            }
            contents.inheritFactories(f.getId(), base.getId());
            // 没有改执行的标准就沿用；审核后另一条变更先办完、已经换成更新一版的，也不退回旧的
            if (base.getStandardId() != null && (f.getStandardId() == null || base.getStandardId() > f.getStandardId())) {
                f.setStandardId(base.getStandardId());
            }
        }
        checkDates(f.getFilingType(), req.filedDate(), expiry);
        f.setFilingNo(req.filingNo().trim());
        f.setFiledDate(req.filedDate());
        f.setExpiryDate(expiry);
        f.setStatus(FilingStatus.FILED);
        f.setCompletedAt(time.now());
        filings.save(f);
        syncCurrentNumber(fg.getId(), specIds);
        audit.log("备案完成", fg.getCode(), f.getFilingType().getLabel() + " " + f.getFilingNo()
                + (f.getExpiryDate() == null ? "" : "，有效期至 " + f.getExpiryDate()));
        return toView(f);
    }

    /** 乱序补录时按现行记录同步，避免历史编号覆盖所有规格。调用方已锁住整个产品。 */
    private void syncCurrentNumber(Long fgItemId, List<Long> specIds) {
        String number = currentOf(fgItemId).getFilingNo();
        lookup.item(fgItemId).setFilingNo(number);
        specIds.forEach(id -> lookup.item(id).setFilingNo(number));
    }

    private void checkDates(FilingType type, LocalDate filedDate, LocalDate expiryDate) {
        if (filedDate.isAfter(time.today())) {
            throw new BizException("完成日期不能晚于今天");
        }
        if (type == FilingType.SPECIAL && expiryDate == null) {
            throw new BizException("特殊化妆品注册证请填写有效期");
        }
        if (expiryDate != null && !expiryDate.isAfter(filedDate)) {
            throw new BizException("有效期要晚于完成日期");
        }
    }

    /** 主数据、导入或升级时自动生成的记录没有日期，核对后补登一次；登记过日期的不能再改。 */
    @Transactional
    public FilingView fillDates(Long id, DatesReq req) {
        List<Long> specIds = items.lockProduct(filings.findFgItemIdById(id).orElseThrow(() -> BizException.notFound("备案记录")));
        ProductFiling f = require(id);
        if (f.getStatus() != FilingStatus.FILED || f.getFiledDate() != null) {
            throw new BizException("只有自动生成、还没有完成日期的备案记录可以补登");
        }
        checkDates(req.filingType(), req.filedDate(), req.expiryDate());
        FilingType before = f.getFilingType();
        f.setFilingType(req.filingType());
        f.setFiledDate(req.filedDate());
        f.setExpiryDate(req.expiryDate());
        filings.save(f);
        syncCurrentNumber(f.getFgItemId(), specIds);
        audit.log("补登备案日期", lookup.item(f.getFgItemId()).getCode(), f.getFilingNo() + "，"
                + (before == f.getFilingType() ? before.getLabel() : before.getLabel() + " → " + f.getFilingType().getLabel()) + "，完成日期 " + f.getFiledDate()
                + (f.getExpiryDate() == null ? "" : "，有效期至 " + f.getExpiryDate()));
        return toView(f);
    }

    @Transactional
    public FilingView withdraw(Long id, WithdrawReq req) {
        ProductFiling f = require(id);
        if (!f.getStatus().isOpen()) {
            throw new BizException("只有还没完成的备案可以撤回");
        }
        f.setStatus(FilingStatus.WITHDRAWN);
        f.setNote(req.reason().trim());
        filings.save(f);
        audit.log("撤回备案", lookup.item(f.getFgItemId()).getCode(), f.getFilingType().getLabel(), f.getNote());
        return toView(f);
    }

    private ProductFiling require(Long id) {
        return filings.lockById(id).orElseThrow(() -> BizException.notFound("备案记录"));
    }

    private FilingView toView(ProductFiling f) {
        return views(List.of(f)).get(0);
    }

    private List<FilingView> views(List<ProductFiling> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        LocalDate today = time.today();
        Map<Long, Item> im = lookup.itemMap();
        List<Long> ids = list.stream().map(ProductFiling::getId).toList();
        Map<Long, Integer> versionNos = versions.findAllById(list.stream().map(ProductFiling::getFormulaVersionId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(FormulaVersion::getId, FormulaVersion::getVersionNo));
        Map<Long, Integer> standardNos = standardRepo.findAllById(list.stream().map(ProductFiling::getStandardId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(ProductStandard::getId, ProductStandard::getVersionNo));
        Map<Long, List<FilingContents.ChangeView>> changes = contents.changesOf(ids);
        Map<Long, List<FilingContents.FactoryView>> factories = contents.factoriesOf(ids);
        Set<Long> fgIds = list.stream().map(ProductFiling::getFgItemId).collect(Collectors.toSet());
        Map<Long, List<ProductFiling>> done = filings.findByFgItemIdInAndStatus(fgIds, FilingStatus.FILED).stream().collect(Collectors.groupingBy(ProductFiling::getFgItemId));
        Set<Long> current = new HashSet<>();
        done.values().forEach(x -> ProductRegistrations.current(x).ifPresent(f -> current.add(f.getId())));
        Map<Long, ProductFiling> renewing = new HashMap<>();
        filings.findByFgItemIdInAndStatusIn(fgIds, OPEN).stream().filter(f -> f.getApplyKind() == FilingApplyKind.RENEWAL)
                .forEach(f -> renewing.merge(f.getFgItemId(), f, (a, b) -> a.getSubmittedDate() != null ? a : b));
        WorkdayCalendarService.Sets cal = workdayCalendar.sets();
        return list.stream().map(f -> {
            Item fg = im.get(f.getFgItemId());
            Long daysLeft = f.getExpiryDate() == null ? null : ChronoUnit.DAYS.between(today, f.getExpiryDate());
            boolean now = current.contains(f.getId());
            return new FilingView(f.getId(), f.getFgItemId(), fg.getCode(), fg.getName(), f.getFormulaVersionId(), versionNos.get(f.getFormulaVersionId()),
                    f.getFilingType(), f.getFilingType().getLabel(), f.getFilingNo(), f.getStatus(), f.getStatus().getLabel(),
                    f.getSubmittedDate(), f.getFiledDate(), f.getExpiryDate(), daysLeft, f.getNote(), f.getCreatedBy(), f.getCreatedAt(),
                    f.getApplyKind(), f.getApplyKind() == null ? null : f.getApplyKind().getLabel(), f.getPreparedBy(), f.getReviewedBy(), f.getReviewedAt(),
                    AnnualReportChecks.needsDate(f, today.getYear()), changes.getOrDefault(f.getId(), List.of()), factories.getOrDefault(f.getId(), List.of()), now,
                    now ? renewal(f, renewing.get(f.getFgItemId()), today, cal) : null, f.getCancelledOn(), f.getCancelKind() == null ? null : f.getCancelKind().getLabel(),
                    f.getCancelReason(), f.getCancelledBy(), f.getStandardId(), standardNos.get(f.getStandardId()),
                    f.getDomesticAgent(), f.getOverseasGmpRef());
        }).toList();
    }

    private static RenewalView renewal(ProductFiling f, ProductFiling renewing, LocalDate today, WorkdayCalendarService.Sets cal) {
        if (f.getExpiryDate() == null || !ProductRegistrations.isSpecial(f)) {
            return null;
        }
        RenewalRule.Window w = RenewalRule.window(f.getExpiryDate(), cal.holidays(), cal.extraWorkdays());
        RenewalRule.State state = RenewalRule.state(f.getExpiryDate(), today, cal.holidays(), cal.extraWorkdays());
        String text;
        if (state == RenewalRule.State.EXPIRED) {
            text = "已于 " + f.getExpiryDate() + " 到期，不能生产和上市放行";
        } else if (renewing != null && renewing.getSubmittedDate() != null) {
            text = "延续申请 " + renewing.getSubmittedDate() + " 已提交，等新的注册证";
        } else {
            text = switch (state) {
                case EARLY -> "延续申请期 " + w.opensOn() + " 至 " + w.closesOn();
                case OPEN -> "可以申请延续，" + w.closesOn() + " 前提出";
                case URGENT -> "延续申请快截止，最晚 " + w.closesOn() + " 提出";
                default -> "已过延续申请期（" + w.closesOn() + " 截止），到期后要重新申请注册";
            };
            if (state != RenewalRule.State.MISSED) {
                boolean hasCal = !cal.holidays().isEmpty() || !cal.extraWorkdays().isEmpty();
                text += (hasCal ? "（已结合节假日历推算）" : "（按周一至周五推算，遇法定节假日会更早）") + (renewing == null ? "" : "，延续资料" + renewing.getStatus().getLabel());
            }
        }
        return new RenewalView(state, w.opensOn(), w.closesOn(), renewing != null, text);
    }
}
