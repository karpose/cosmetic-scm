package com.cosmetic.scm.plm;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AnnualReportStatus;
import com.cosmetic.scm.domain.FilingReviewSubject;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.rules.AnnualReportRule;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 普通化妆品年度报告：登记内容 → 质量安全负责人审核真实性、准确性 → 登记已提交（主体责任规定第十六条第二款）。
 * 系统不对接备案平台，只留审核和提交的记录，到期没提交的提醒。
 */
@Service
@RequiredArgsConstructor
public class AnnualReportService {

    private final AnnualReportRepository reports;
    private final ProductFilingRepository filings;
    private final FilingReviews reviews;
    private final ItemRepository items;
    private final MfgOrderRepository orders;
    private final MasterLookup lookup;
    private final SignatureService signature;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record CreateReq(@NotNull(message = "请选择成品") Long fgItemId, @NotNull(message = "请填写提交年度") Integer reportYear,
                            @NotBlank(message = "请填写生产、进口情况") @Size(max = 1000) String production,
                            @NotBlank(message = "请填写符合法规和标准的情况") @Size(max = 1000) String compliance) {
    }

    public record ResubmitReq(@NotBlank(message = "请填写生产、进口情况") @Size(max = 1000) String production,
                              @NotBlank(message = "请填写符合法规和标准的情况") @Size(max = 1000) String compliance,
                              @NotBlank(message = "请写明整改情况") @Size(max = 500) String fixNote) {
    }

    public record SubmitReq(@NotNull(message = "请选择提交日期") LocalDate submittedDate, @Size(max = 60) String receiptNo) {
    }

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 300) String reason) {
    }

    public record ReportView(Long id, Long fgItemId, String fgCode, String fgName, Integer reportYear, String filingNo, String production, String compliance,
                             AnnualReportStatus status, String statusLabel, String createdBy, LocalDateTime createdAt, String preparedBy, String reviewedBy,
                             LocalDateTime reviewedAt, LocalDate submittedDate, String receiptNo, String submittedBy, String voidReason, String voidedBy, LocalDateTime voidedAt) {
    }

    public record Ledger(int year, LocalDate deadline, boolean overdue, List<AnnualReportChecks.Due> due, List<AnnualReportChecks.Due> unknown, List<ReportView> reports) {
    }

    @Transactional(readOnly = true)
    public Ledger ledger() {
        LocalDate today = time.today();
        AnnualReportChecks.Status s = status(today.getYear());
        return new Ledger(today.getYear(), AnnualReportRule.deadline(today.getYear()), today.isAfter(AnnualReportRule.deadline(today.getYear())),
                s.due(), s.unknown(), views(reports.findTop300ByOrderByIdDesc()));
    }

    /** 这个提交年度要报还没报的。 */
    @Transactional(readOnly = true)
    public AnnualReportChecks.Status status(int year) {
        return AnnualReportChecks.status(filings, reports, lookup.itemMap(), year);
    }

    @Transactional(readOnly = true)
    public List<ReportView> pendingReview() {
        return views(reports.findByStatusOrderById(AnnualReportStatus.REVIEWING));
    }

    @Transactional(readOnly = true)
    public List<ReportView> listAll() {
        return views(reports.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<FilingReviews.ReviewView> reviewsOf(Long id) {
        return reviews.of(FilingReviewSubject.ANNUAL, id);
    }

    /** 填写参考：上一年这个成品在系统里完工入库的批数和数量。 */
    @Transactional(readOnly = true)
    public String productionFact(Long fgItemId, int reportYear) {
        int y = reportYear - 1;
        List<MfgOrder> done = orders.findByFgItemIdAndStatusAndCompletedAtGreaterThanEqualAndCompletedAtLessThanOrderByIdDesc(fgItemId, MoStatus.COMPLETED,
                LocalDate.of(y, 1, 1).atStartOfDay(), LocalDate.of(reportYear, 1, 1).atStartOfDay());
        if (done.isEmpty()) {
            return y + " 年系统里没有完工入库";
        }
        BigDecimal qty = done.stream().map(m -> m.getReceivedQty() == null ? m.getActualQty() : m.getReceivedQty()).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return y + " 年完工入库 " + done.size() + " 批，共 " + qty.stripTrailingZeros().toPlainString() + " " + lookup.item(fgItemId).getUnit();
    }

    /** 同一成品同一年度只能有一份有效的，先锁成品再查重。 */
    @LocksFirst
    @Transactional
    public ReportView create(CreateReq req) {
        Item fg = items.lockById(req.fgItemId()).orElseThrow(() -> BizException.notFound("成品"));
        if (fg.getMainItemId() != null) {
            throw new BizException(fg.getName() + " 是其他规格，年度报告按备案登记在主规格 " + lookup.item(fg.getMainItemId()).getName() + " 上");
        }
        int thisYear = time.today().getYear();
        if (req.reportYear() < thisYear - 5 || req.reportYear() > thisYear + 1) {
            throw new BizException("提交年度只能填 " + (thisYear - 5) + " 到 " + (thisYear + 1));
        }
        if (!AnnualReportChecks.isGeneral(filings.findByFgItemIdAndStatusOrderByIdDesc(fg.getId(), com.cosmetic.scm.domain.FilingStatus.FILED))) {
            throw new BizException(fg.getName() + " 没有已完成的普通化妆品备案，不用提交年度报告");
        }
        if (reports.existsByFgItemIdAndReportYearAndStatusIn(fg.getId(), req.reportYear(),
                List.of(AnnualReportStatus.REVIEWING, AnnualReportStatus.REJECTED, AnnualReportStatus.APPROVED, AnnualReportStatus.SUBMITTED))) {
            throw new BizException(fg.getName() + " " + req.reportYear() + " 年度的报告已经登记过");
        }
        AnnualReport r = new AnnualReport();
        r.setFgItemId(fg.getId());
        r.setReportYear(req.reportYear());
        r.setFilingNo(fg.getFilingNo());
        r.setProduction(req.production().trim());
        r.setCompliance(req.compliance().trim());
        r.setStatus(AnnualReportStatus.REVIEWING);
        r.setCreatedBy(currentUser.usernameOrSystem());
        r.setPreparedBy(r.getCreatedBy());
        r.setCreatedAt(time.now());
        r.setDupKey(fg.getId() + "/" + req.reportYear());
        reports.save(r);
        audit.log("年度报告送审", fg.getCode(), req.reportYear() + " 年度");
        return view(r);
    }

    @LocksFirst
    @Transactional
    public ReportView review(Long id, FilingReviews.ReviewReq req) {
        AnnualReport r = require(id, AnnualReportStatus.REVIEWING, "审核");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(r.getPreparedBy()) || signer.getUsername().equals(r.getCreatedBy())) {
            throw new BizException("审核人不能是登记或送审的人");
        }
        LocalDateTime now = time.now();
        FilingReview done = reviews.record(FilingReviewSubject.ANNUAL, id, req, signer.getUsername(), now);
        r.setStatus(done.isPassed() ? AnnualReportStatus.APPROVED : AnnualReportStatus.REJECTED);
        r.setReviewedBy(done.isPassed() ? signer.getUsername() : null);
        r.setReviewedAt(done.isPassed() ? now : null);
        reports.save(r);
        audit.log(done.isPassed() ? "年度报告审核通过" : "年度报告要整改", lookup.item(r.getFgItemId()).getCode(),
                r.getReportYear() + " 年度，第 " + done.getRoundNo() + " 轮" + (done.isPassed() ? "" : "，" + FilingReviews.problems(req)), done.getConclusion());
        return view(r);
    }

    @LocksFirst
    @Transactional
    public ReportView resubmit(Long id, ResubmitReq req) {
        AnnualReport r = require(id, AnnualReportStatus.REJECTED, "重新送审");
        String me = currentUser.usernameOrSystem();
        reviews.fixed(FilingReviewSubject.ANNUAL, id, req.fixNote(), me, time.now());
        String before = "生产、进口情况：" + r.getProduction() + "；符合情况：" + r.getCompliance();
        r.setProduction(req.production().trim());
        r.setCompliance(req.compliance().trim());
        r.setPreparedBy(me);
        r.setStatus(AnnualReportStatus.REVIEWING);
        reports.save(r);
        audit.log("年度报告整改后送审", lookup.item(r.getFgItemId()).getCode(), r.getReportYear() + " 年度，修改前 " + before, req.fixNote().trim());
        return view(r);
    }

    /** 登记已在备案平台提交。 */
    @LocksFirst
    @Transactional
    public ReportView submit(Long id, SubmitReq req) {
        AnnualReport r = require(id, AnnualReportStatus.APPROVED, "登记提交");
        if (req.submittedDate().isAfter(time.today())) {
            throw new BizException("提交日期不能晚于今天");
        }
        if (req.submittedDate().isBefore(r.getReviewedAt().toLocalDate())) {
            throw new BizException("提交日期不能早于审核通过的日期 " + r.getReviewedAt().toLocalDate());
        }
        if (req.submittedDate().isBefore(AnnualReportRule.opens(r.getReportYear()))) {
            throw new BizException(r.getReportYear() + " 年度的报告从 " + AnnualReportRule.opens(r.getReportYear()) + " 起提交");
        }
        r.setSubmittedDate(req.submittedDate());
        r.setReceiptNo(FilingReviews.blank(req.receiptNo()));
        r.setSubmittedBy(currentUser.usernameOrSystem());
        r.setStatus(AnnualReportStatus.SUBMITTED);
        reports.save(r);
        audit.log("提交年度报告", lookup.item(r.getFgItemId()).getCode(), r.getReportYear() + " 年度，" + req.submittedDate() + " 提交，审核人 " + r.getReviewedBy());
        return view(r);
    }

    @LocksFirst
    @Transactional
    public ReportView voidReport(Long id, VoidReq req) {
        AnnualReport r = reports.lockById(id).orElseThrow(() -> BizException.notFound("年度报告"));
        if (r.getStatus() == AnnualReportStatus.VOID) {
            throw new BizException("这份年度报告已经作废");
        }
        r.setStatus(AnnualReportStatus.VOID);
        r.setVoidReason(req.reason().trim());
        r.setVoidedBy(currentUser.usernameOrSystem());
        r.setVoidedAt(time.now());
        r.setDupKey(null);
        reports.save(r);
        audit.log("作废年度报告", lookup.item(r.getFgItemId()).getCode(), r.getReportYear() + " 年度", r.getVoidReason());
        return view(r);
    }

    private AnnualReport require(Long id, AnnualReportStatus need, String action) {
        AnnualReport r = reports.lockById(id).orElseThrow(() -> BizException.notFound("年度报告"));
        if (r.getStatus() != need) {
            throw new BizException("这份年度报告当前为" + r.getStatus().getLabel() + "，不能" + action);
        }
        return r;
    }

    private ReportView view(AnnualReport r) {
        return views(List.of(r)).get(0);
    }

    private List<ReportView> views(List<AnnualReport> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Item> im = lookup.itemMap();
        return list.stream().map(r -> {
            Item i = im.get(r.getFgItemId());
            return new ReportView(r.getId(), r.getFgItemId(), i.getCode(), i.getName(), r.getReportYear(), r.getFilingNo(), r.getProduction(), r.getCompliance(),
                    r.getStatus(), r.getStatus().getLabel(), r.getCreatedBy(), r.getCreatedAt(), r.getPreparedBy(), r.getReviewedBy(), r.getReviewedAt(),
                    r.getSubmittedDate(), r.getReceiptNo(), r.getSubmittedBy(), r.getVoidReason(), r.getVoidedBy(), r.getVoidedAt());
        }).toList();
    }
}
