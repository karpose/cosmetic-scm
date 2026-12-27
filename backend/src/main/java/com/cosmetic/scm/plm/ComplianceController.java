package com.cosmetic.scm.plm;

import java.util.List;

import com.cosmetic.scm.plm.ComplianceService.ApproveReq;
import com.cosmetic.scm.plm.ComplianceService.CreateReq;
import com.cosmetic.scm.plm.ComplianceService.DocView;
import com.cosmetic.scm.plm.ComplianceService.IngredientList;
import com.cosmetic.scm.plm.ComplianceService.NoteReq;
import com.cosmetic.scm.plm.ComplianceService.ProductStatus;
import com.cosmetic.scm.security.FormulaAccess;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 主数据和质量人员登记，质量安全负责人签批。查看所有内部岗位都可以。 */
@RestController
@RequestMapping("/api/compliance")
@RequiredArgsConstructor
public class ComplianceController {

    private final ComplianceService compliance;
    private final com.cosmetic.scm.master.RegulatoryService regulatory;
    private final ProductEvidence evidence;

    public record ComplianceSummary(long totalWithFormula, long completeCount, long incompleteCount, long staleCount,
                                    long pendingDocCount, long activeRuleCount, long violationCount, long gapCount,
                                    Double completeRatePct) {
    }

    @GetMapping("/products")
    public List<ProductStatus> products() {
        return compliance.statuses();
    }

    @GetMapping("/summary")
    public ComplianceSummary summary() {
        List<ProductStatus> ps = compliance.statuses().stream().filter(p -> p.versionId() != null).toList();
        long total = ps.size();
        long complete = ps.stream().filter(ProductStatus::complete).count();
        long incomplete = total - complete;
        long stale = ps.stream().filter(p -> "STALE".equals(p.safety()) || "STALE".equals(p.label())).count();
        long pendingDocs = compliance.pendingDocCount();
        var cmp = regulatory.compare();
        Double rate = total == 0 ? null : Math.round(complete * 1000.0 / total) / 10.0;
        return new ComplianceSummary(total, complete, incomplete, stale, pendingDocs,
                cmp.activeRules(), cmp.violations().size(), cmp.gaps().size(), rate);
    }

    @GetMapping("/docs")
    public List<DocView> docs() {
        return compliance.list();
    }

    /** 每个成品的检验报告和功效依据齐不齐。 */
    @GetMapping("/evidence")
    public List<ProductEvidence.Row> evidence() {
        return evidence.all();
    }

    @GetMapping("/evidence/options")
    public EvidenceOptions evidenceOptions() {
        return EvidenceOptions.ALL;
    }

    @PutMapping("/products/{fgItemId}/claims")
    @PreAuthorize("hasAnyRole('MASTER_DATA','QA','QSO','RA')")
    public void saveClaims(@PathVariable Long fgItemId, @Valid @RequestBody ComplianceService.ClaimsReq req) {
        compliance.saveClaims(fgItemId, req);
    }

    @PostMapping("/docs/{id}/summary")
    @PreAuthorize("hasAnyRole('MASTER_DATA','QA','QSO','RA')")
    public DocView publishSummary(@PathVariable Long id, @Valid @RequestBody ComplianceService.SummaryReq req) {
        return compliance.publishSummary(id, req);
    }

    @GetMapping("/products/{fgItemId}/ingredients")
    public IngredientList ingredients(@PathVariable Long fgItemId) {
        FormulaAccess.require();
        return compliance.ingredients(fgItemId);
    }

    @PostMapping("/docs")
    @PreAuthorize("hasAnyRole('MASTER_DATA','QA','QSO','RA','RD')")
    public DocView create(@Valid @RequestBody CreateReq req) {
        return compliance.create(req);
    }

    @PostMapping("/docs/{id}/approve")
    @PreAuthorize("hasRole('QSO')")
    public DocView approve(@PathVariable Long id, @Valid @RequestBody ApproveReq req) {
        return compliance.approve(id, req);
    }

    @PostMapping("/docs/{id}/reject")
    @PreAuthorize("hasRole('QSO')")
    public DocView reject(@PathVariable Long id, @Valid @RequestBody NoteReq req) {
        return compliance.reject(id, req);
    }

    @PostMapping("/docs/{id}/void")
    @PreAuthorize("hasRole('QSO')")
    public DocView voidDoc(@PathVariable Long id, @Valid @RequestBody NoteReq req) {
        return compliance.voidDoc(id, req);
    }
}
