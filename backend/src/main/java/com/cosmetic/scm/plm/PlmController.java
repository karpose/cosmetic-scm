package com.cosmetic.scm.plm;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.plm.FilingService.CompleteReq;
import com.cosmetic.scm.plm.FilingService.FilingReq;
import com.cosmetic.scm.plm.FilingService.FilingView;
import com.cosmetic.scm.plm.FilingService.WithdrawReq;
import com.cosmetic.scm.plm.FormulaService.ApproveReq;
import com.cosmetic.scm.plm.FormulaService.DraftReq;
import com.cosmetic.scm.plm.FormulaService.RejectReq;
import com.cosmetic.scm.plm.FormulaService.VersionView;
import com.cosmetic.scm.plm.PlmInsightsService.PifView;
import com.cosmetic.scm.plm.PlmInsightsService.ProductReadinessRow;
import com.cosmetic.scm.plm.PlmInsightsService.VersionDiffView;
import com.cosmetic.scm.plm.PlmInsightsService.WhereUsedRow;
import com.cosmetic.scm.security.SignatureService;
import com.cosmetic.scm.security.FormulaAccess;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 配方版本、备案、PIF 档案与原料反查：主数据或管理员发起变更，只有质量安全负责人能签批生效。 */
@RestController
@RequestMapping("/api/plm")
@RequiredArgsConstructor
public class PlmController {

    private final FormulaService formulas;
    private final FilingService filings;
    private final PlmInsightsService insights;
    private final FormulaCostService costs;
    private final SignatureService signature;

    @GetMapping("/formulas/summary")
    public FormulaService.FormulaSummary formulaSummary() {
        return formulas.summary();
    }

    @GetMapping("/formulas")
    public List<VersionView> formulas() {
        return FormulaAccess.hidden() ? formulas.list().stream().map(VersionView::withoutFormula).toList() : formulas.list();
    }

    @GetMapping("/formulas/compare")
    public VersionDiffView compare(@RequestParam Long fromVersionId, @RequestParam Long toVersionId) {
        FormulaAccess.require();
        return insights.compareVersions(fromVersionId, toVersionId);
    }

    /** 研发配方时按选的原料和用量算原料成本，只算不保存。能看配方的岗位都能用；协议价和采购价另按价格权限。 */
    @PostMapping("/formula-cost")
    public FormulaCostService.CostView cost(@Valid @RequestBody FormulaCostService.CostReq req) {
        FormulaAccess.require();
        return costs.calculate(req);
    }

    @GetMapping("/pif/{fgItemId}")
    public PifView pif(@PathVariable Long fgItemId) {
        FormulaAccess.require();
        return insights.pif(fgItemId);
    }

    @GetMapping("/where-used/{itemId}")
    public List<WhereUsedRow> whereUsed(@PathVariable Long itemId) {
        FormulaAccess.require();
        return insights.whereUsed(itemId);
    }

    @GetMapping("/readiness")
    public List<ProductReadinessRow> readiness() {
        return insights.productReadiness();
    }

    @PostMapping("/formulas/{fgItemId}/draft")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD')")
    public VersionView draft(@PathVariable Long fgItemId, @Valid @RequestBody DraftReq req) {
        return formulas.createDraft(fgItemId, req);
    }

    @PutMapping("/versions/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD')")
    public VersionView update(@PathVariable Long id, @Valid @RequestBody DraftReq req) {
        return formulas.updateDraft(id, req);
    }

    @PostMapping("/versions/{id}/submit")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD')")
    public VersionView submit(@PathVariable Long id) {
        return formulas.submit(id);
    }

    @PostMapping("/versions/{id}/discard")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD')")
    public VersionView discard(@PathVariable Long id) {
        return formulas.discard(id);
    }

    @PostMapping("/versions/{id}/approve")
    @PreAuthorize("hasRole('QSO')")
    public VersionView approve(@PathVariable Long id, @Valid @RequestBody ApproveReq req) {
        return formulas.approve(id, signature.verify(req.password()));
    }

    /** 待签批的首版配方，供质量安全负责人批量签批。 */
    @GetMapping("/versions/pending-first")
    @PreAuthorize("hasRole('QSO')")
    public List<FormulaService.FirstVersionRow> pendingFirst() {
        return formulas.pendingFirst();
    }

    @PostMapping("/versions/approve-first")
    @PreAuthorize("hasRole('QSO')")
    public java.util.Map<String, Integer> approveFirst(@Valid @RequestBody FormulaService.ApproveFirstReq req) {
        return java.util.Map.of("approved", formulas.approveFirst(req.ids(), signature.verify(req.password())));
    }

    @PostMapping("/versions/{id}/reject")
    @PreAuthorize("hasRole('QSO')")
    public VersionView reject(@PathVariable Long id, @Valid @RequestBody RejectReq req) {
        return formulas.reject(id, req, signature.verify(req.password()));
    }

    @GetMapping("/filings")
    public List<FilingView> filings() {
        return filings.list();
    }

    @PostMapping("/filings")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','QA','QSO','RA')")
    public FilingView createFiling(@Valid @RequestBody FilingReq req) {
        return filings.create(req);
    }

    @PostMapping("/filings/{id}/complete")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','QA','QSO','RA')")
    public FilingView completeFiling(@PathVariable Long id, @Valid @RequestBody CompleteReq req) {
        return filings.complete(id, req);
    }

    @PostMapping("/filings/{id}/withdraw")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','QA','QSO','RA')")
    public FilingView withdrawFiling(@PathVariable Long id, @Valid @RequestBody WithdrawReq req) {
        return filings.withdraw(id, req);
    }
}
