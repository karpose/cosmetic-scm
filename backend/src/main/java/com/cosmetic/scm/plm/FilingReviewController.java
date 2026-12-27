package com.cosmetic.scm.plm;

import java.util.List;
import java.util.Map;

import com.cosmetic.scm.plm.AnnualReportService.Ledger;
import com.cosmetic.scm.plm.AnnualReportService.ReportView;
import com.cosmetic.scm.plm.FilingReviews.ReviewReq;
import com.cosmetic.scm.plm.FilingReviews.ReviewView;
import com.cosmetic.scm.plm.FilingService.FilingView;
import com.cosmetic.scm.plm.FilingService.ReviewFact;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 注册备案资料提交前审核、普通化妆品年度报告。审核只给质量安全负责人。 */
@RestController
@RequestMapping("/api/plm")
@RequiredArgsConstructor
public class FilingReviewController {

    private static final String FILERS = "hasAnyRole('ADMIN','MASTER_DATA','QA','QSO','RA')";

    private final FilingService filings;
    private final AnnualReportService annual;

    @GetMapping("/filings/{id}/reviews")
    public List<ReviewView> reviews(@PathVariable Long id) {
        return filings.reviewsOf(id);
    }

    @GetMapping("/filings/{id}/review-facts")
    public List<ReviewFact> facts(@PathVariable Long id) {
        return filings.facts(id);
    }

    @PostMapping("/filings/{id}/review")
    @PreAuthorize("hasRole('QSO')")
    public FilingView review(@PathVariable Long id, @Valid @RequestBody ReviewReq req) {
        return filings.review(id, req);
    }

    @PostMapping("/filings/{id}/resubmit")
    @PreAuthorize(FILERS)
    public FilingView resubmit(@PathVariable Long id, @Valid @RequestBody FilingService.ResubmitReq req) {
        return filings.resubmit(id, req);
    }

    @PostMapping("/filings/{id}/reopen")
    @PreAuthorize(FILERS)
    public FilingView reopen(@PathVariable Long id, @Valid @RequestBody FilingService.WithdrawReq req) {
        return filings.reopen(id, req);
    }

    @PostMapping("/filings/{id}/submit")
    @PreAuthorize(FILERS)
    public FilingView submit(@PathVariable Long id, @Valid @RequestBody FilingService.SubmitReq req) {
        return filings.submit(id, req);
    }

    /** 变更事项的依据和要准备的资料。 */
    @GetMapping("/filings/change-items")
    public List<FilingContents.ItemOption> changeItems() {
        return FilingContents.options();
    }

    @PostMapping("/filings/{id}/content")
    @PreAuthorize(FILERS)
    public FilingView updateContent(@PathVariable Long id, @Valid @RequestBody FilingService.ContentReq req) {
        return filings.updateContent(id, req);
    }

    @PostMapping("/filings/{id}/factories")
    @PreAuthorize("hasRole('QSO')")
    public FilingView declareFactories(@PathVariable Long id, @Valid @RequestBody FilingService.FactoriesReq req) {
        return filings.declareFactories(id, req);
    }

    @PostMapping("/filings/{id}/standard")
    @PreAuthorize("hasRole('QSO')")
    public FilingView declareStandard(@PathVariable Long id, @Valid @RequestBody FilingService.StandardReq req) {
        return filings.declareStandard(id, req);
    }

    @PostMapping("/products/{fgItemId}/cancel-filing")
    @PreAuthorize("hasRole('QSO')")
    public FilingView cancel(@PathVariable Long fgItemId, @Valid @RequestBody FilingService.CancelReq req) {
        return filings.cancel(fgItemId, req);
    }

    @PostMapping("/filings/{id}/dates")
    @PreAuthorize(FILERS)
    public FilingView fillDates(@PathVariable Long id, @Valid @RequestBody FilingService.DatesReq req) {
        return filings.fillDates(id, req);
    }

    @GetMapping("/annual-reports")
    public Ledger annualReports() {
        return annual.ledger();
    }

    @GetMapping("/annual-reports/production-fact")
    public Map<String, String> productionFact(@RequestParam Long fgItemId, @RequestParam int reportYear) {
        return Map.of("text", annual.productionFact(fgItemId, reportYear));
    }

    @GetMapping("/annual-reports/{id}/reviews")
    public List<ReviewView> annualReviews(@PathVariable Long id) {
        return annual.reviewsOf(id);
    }

    @PostMapping("/annual-reports")
    @PreAuthorize(FILERS)
    public ReportView createAnnual(@Valid @RequestBody AnnualReportService.CreateReq req) {
        return annual.create(req);
    }

    @PostMapping("/annual-reports/{id}/review")
    @PreAuthorize("hasRole('QSO')")
    public ReportView reviewAnnual(@PathVariable Long id, @Valid @RequestBody ReviewReq req) {
        return annual.review(id, req);
    }

    @PostMapping("/annual-reports/{id}/resubmit")
    @PreAuthorize(FILERS)
    public ReportView resubmitAnnual(@PathVariable Long id, @Valid @RequestBody AnnualReportService.ResubmitReq req) {
        return annual.resubmit(id, req);
    }

    @PostMapping("/annual-reports/{id}/submit")
    @PreAuthorize(FILERS)
    public ReportView submitAnnual(@PathVariable Long id, @Valid @RequestBody AnnualReportService.SubmitReq req) {
        return annual.submit(id, req);
    }

    @PostMapping("/annual-reports/{id}/void")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public ReportView voidAnnual(@PathVariable Long id, @Valid @RequestBody AnnualReportService.VoidReq req) {
        return annual.voidReport(id, req);
    }
}
