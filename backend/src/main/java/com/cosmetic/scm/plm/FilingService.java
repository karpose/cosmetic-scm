package com.cosmetic.scm.plm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ComplianceDocType;
import com.cosmetic.scm.domain.FilingApplyKind;
import com.cosmetic.scm.domain.FilingReviewItem;
import com.cosmetic.scm.domain.FilingReviewSubject;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.SpecStatus;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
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

    /** 注册证到期前多少天开始提醒。 */
    public static final int EXPIRY_WARN_DAYS = 180;

    private final ProductFilingRepository filings;
    private final FormulaVersionRepository versions;
    private final ItemRepository items;
    private final FormulaLineRepository lines;
    private final FilingReviews reviews;
    private final ComplianceService compliance;
    private final QualitySpecRepository specs;
    private final SignatureService signature;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record FilingReq(@NotNull(message = "请选择成品") Long fgItemId,
                            @NotNull FilingType filingType,
                            @NotNull(message = "请选择申请类别") FilingApplyKind applyKind,
                            Long formulaVersionId,
                            @Size(max = 300) String note) {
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
                             boolean dateNeeded) {
    }

    @Transactional(readOnly = true)
    public List<FilingView> list() {
        return filings.findTop300ByOrderByIdDesc().stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public List<FilingView> listByItem(Long fgItemId) {
        return filings.findByFgItemIdOrderByIdDesc(fgItemId).stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public List<FilingView> listAll() {
        return filings.findAll(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id"))
                .stream().map(this::toView).toList();
    }

    /** 已完成、有有效期、将在提醒窗口内到期（含已过期）的注册证。 */
    @Transactional(readOnly = true)
    public List<FilingView> expiring() {
        LocalDate limit = time.today().plusDays(EXPIRY_WARN_DAYS);
        return filings.findByStatus(FilingStatus.FILED).stream()
                .filter(f -> f.getExpiryDate() != null && !f.getExpiryDate().isAfter(limit))
                .map(this::toView).toList();
    }

    @Transactional
    public FilingView create(FilingReq req) {
        Item fg = lookup.item(req.fgItemId());
        if (fg.getItemType() != ItemType.FG) {
            throw new BizException(fg.getName() + " 不是成品，不需要备案");
        }
        if (req.formulaVersionId() != null) {
            FormulaVersion v = versions.findById(req.formulaVersionId()).orElseThrow(() -> BizException.notFound("配方版本"));
            if (!v.getFgItemId().equals(fg.getId())) {
                throw new BizException("V" + v.getVersionNo() + " 不是 " + fg.getName() + " 的配方版本");
            }
        }
        ProductFiling f = new ProductFiling();
        f.setFgItemId(fg.getId());
        f.setFormulaVersionId(req.formulaVersionId());
        f.setFilingType(req.filingType());
        f.setApplyKind(req.applyKind());
        f.setStatus(FilingStatus.REVIEWING);
        f.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        f.setCreatedBy(currentUser.usernameOrSystem());
        f.setPreparedBy(f.getCreatedBy());
        f.setCreatedAt(time.now());
        filings.save(f);
        audit.log("备案资料送审", fg.getCode(), req.filingType().getLabel() + "（" + req.applyKind().getLabel() + "）", f.getNote());
        return toView(f);
    }

    /** 质量安全负责人逐项审核。有一项要整改就退回，整改后重新送审；没审核通过不能登记提交。 */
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
        f.setStatus(r.isPassed() ? FilingStatus.APPROVED : FilingStatus.REJECTED);
        f.setReviewedBy(r.isPassed() ? signer.getUsername() : null);
        f.setReviewedAt(r.isPassed() ? now : null);
        f.setReviewedFormula(r.isPassed() ? formulaHash(f) : null);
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

    private void toReview(ProductFiling f, String by) {
        f.setStatus(FilingStatus.REVIEWING);
        f.setPreparedBy(by);
        f.setReviewedBy(null);
        f.setReviewedAt(null);
        f.setReviewedFormula(null);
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
            FormulaVersion v = versions.findById(f.getFormulaVersionId()).orElseThrow(() -> BizException.notFound("配方版本"));
            if (v.getStatus() == FormulaStatus.DISCARDED) {
                throw new BizException("配方 V" + v.getVersionNo() + " 已作废，请撤回这条备案");
            }
            if (!Objects.equals(f.getReviewedFormula(), formulaHash(f))) {
                throw new BizException("审核通过后配方 V" + v.getVersionNo() + " 又改过，请重新送审");
            }
        }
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
        return filings.findByStatusOrderById(status).stream().map(this::toView).toList();
    }

    /** 审核参考：配方、合规资料、质量标准在系统里的状态。检验报告系统里没有结构化数据，看附件。 */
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
        out.add(fact(FilingReviewItem.STANDARD, spec.isPresent(), spec.map(x -> "质量标准第 " + x.getVersionNo() + " 版生效").orElse("没有生效的质量标准")));
        out.add(doc(FilingReviewItem.LABEL, fg, v, ComplianceDocType.LABEL));
        out.add(fact(FilingReviewItem.TEST_REPORT, false, "请看附件里的检验报告"));
        out.add(doc(FilingReviewItem.SAFETY, fg, v, ComplianceDocType.SAFETY));
        out.add(doc(FilingReviewItem.EFFICACY, fg, v, ComplianceDocType.EFFICACY));
        return out;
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

    private static ReviewFact fact(FilingReviewItem item, boolean ok, String detail) {
        return new ReviewFact(item, item.getLabel(), ok, detail);
    }

    private String formulaHash(ProductFiling f) {
        if (f.getFormulaVersionId() == null) {
            return null;
        }
        String text = lines.findByVersionIdOrderByLineNo(f.getFormulaVersionId()).stream()
                .map(l -> l.getItemId() + ":" + l.getQtyPer().stripTrailingZeros().toPlainString() + ":" + l.getSupplyMode()).sorted()
                .collect(Collectors.joining(","));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireStatus(ProductFiling f, FilingStatus need, String action) {
        if (f.getStatus() != need) {
            throw new BizException("这条备案当前为" + f.getStatus().getLabel() + "，不能" + action);
        }
    }

    @Transactional
    public FilingView complete(Long id, CompleteReq req) {
        ProductFiling f = require(id);
        if (f.getStatus() != FilingStatus.SUBMITTED) {
            throw new BizException("这条备案当前为" + f.getStatus().getLabel() + "，不能登记完成");
        }
        checkDates(f.getFilingType(), req.filedDate(), req.expiryDate());
        f.setFilingNo(req.filingNo().trim());
        f.setFiledDate(req.filedDate());
        f.setExpiryDate(req.expiryDate());
        f.setStatus(FilingStatus.FILED);
        filings.save(f);
        Item fg = lookup.item(f.getFgItemId());
        fg.setFilingNo(f.getFilingNo());
        items.save(fg);
        audit.log("备案完成", fg.getCode(), f.getFilingType().getLabel() + " " + f.getFilingNo()
                + (f.getExpiryDate() == null ? "" : "，有效期至 " + f.getExpiryDate()));
        return toView(f);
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
    @LocksFirst
    @Transactional
    public FilingView fillDates(Long id, DatesReq req) {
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
        audit.log("补登备案日期", lookup.item(f.getFgItemId()).getCode(), f.getFilingNo() + "，"
                + (before == f.getFilingType() ? before.getLabel() : before.getLabel() + " → " + f.getFilingType().getLabel()) + "，完成日期 " + f.getFiledDate()
                + (f.getExpiryDate() == null ? "" : "，有效期至 " + f.getExpiryDate()));
        return toView(f);
    }

    @Transactional
    public FilingView withdraw(Long id, WithdrawReq req) {
        ProductFiling f = require(id);
        if (f.getStatus() == FilingStatus.FILED || f.getStatus() == FilingStatus.WITHDRAWN) {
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
        Map<Long, Item> im = lookup.itemMap();
        Item fg = im.get(f.getFgItemId());
        Integer versionNo = f.getFormulaVersionId() == null ? null
                : versions.findById(f.getFormulaVersionId()).map(FormulaVersion::getVersionNo).orElse(null);
        Long daysLeft = f.getExpiryDate() == null ? null : ChronoUnit.DAYS.between(time.today(), f.getExpiryDate());
        return new FilingView(f.getId(), f.getFgItemId(), fg.getCode(), fg.getName(), f.getFormulaVersionId(), versionNo,
                f.getFilingType(), f.getFilingType().getLabel(), f.getFilingNo(), f.getStatus(), f.getStatus().getLabel(),
                f.getSubmittedDate(), f.getFiledDate(), f.getExpiryDate(), daysLeft, f.getNote(), f.getCreatedBy(), f.getCreatedAt(),
                f.getApplyKind(), f.getApplyKind() == null ? null : f.getApplyKind().getLabel(), f.getPreparedBy(), f.getReviewedBy(), f.getReviewedAt(),
                AnnualReportChecks.needsDate(f, time.today().getYear()));
    }
}
