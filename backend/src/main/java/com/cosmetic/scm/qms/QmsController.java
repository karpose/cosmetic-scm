package com.cosmetic.scm.qms;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.qms.DeviationService.CapaDoneReq;
import com.cosmetic.scm.qms.DeviationService.CapaReq;
import com.cosmetic.scm.qms.DeviationService.CapaVerifyReq;
import com.cosmetic.scm.qms.DeviationService.CapaView;
import com.cosmetic.scm.qms.DeviationService.CloseReq;
import com.cosmetic.scm.qms.DeviationService.DeviationReq;
import com.cosmetic.scm.qms.DeviationService.DeviationView;
import com.cosmetic.scm.qms.DeviationService.InvestigateReq;
import com.cosmetic.scm.qms.DeviationService.QmsClosureBoard;
import com.cosmetic.scm.qms.RetainService.DestroyReq;
import com.cosmetic.scm.qms.RetainService.SampleView;
import com.cosmetic.scm.qms.RetainService.UseReq;
import com.cosmetic.scm.qms.SupplierAuditService.AuditReq;
import com.cosmetic.scm.qms.SupplierAuditService.AuditView;
import com.cosmetic.scm.qms.SupplierAuditService.PartnerRow;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 质量体系：偏差任何业务岗位都能登记，调查、关闭、验证和签批由质量人员处理。 */
@RestController
@RequestMapping("/api/qms")
@RequiredArgsConstructor
public class QmsController {

    private static final String CAN_REPORT = "hasAnyRole('ADMIN','PURCHASE','WAREHOUSE','PRODUCTION','QA','QSO','SALES')";
    private static final String QUALITY = "hasAnyRole('QA','QSO')";

    private final DeviationService deviations;
    private final SupplierAuditService audits;
    private final RetainService retains;
    private final RetainSiteService retainSites;
    private final RetainObservationService retainObservations;
    private final MajorRiskService majorRisks;
    private final com.cosmetic.scm.analytics.QualityGovernanceService qualityGov;
    private final SignatureService signature;

    public record PlanCompleteReq(Long auditId) {
    }

    public record PlanCancelReq(String reason) {
    }

    @GetMapping("/summary")
    public com.cosmetic.scm.analytics.QualityGovernanceService.QmsSummary summary() {
        return qualityGov.qmsSummary();
    }

    @GetMapping("/closure-board")
    public QmsClosureBoard closureBoard() {
        return deviations.closureBoard();
    }

    @GetMapping("/deviations")
    public List<DeviationView> deviations() {
        return deviations.list();
    }

    @GetMapping("/deviations/{id}")
    public DeviationView getDeviation(@PathVariable Long id) {
        return deviations.getDeviation(id);
    }

    @PostMapping("/deviations")
    @PreAuthorize(CAN_REPORT)
    public DeviationView createDeviation(@Valid @RequestBody DeviationReq req) {
        return deviations.create(req);
    }

    @PostMapping("/deviations/{id}/investigate")
    @PreAuthorize(QUALITY)
    public DeviationView investigate(@PathVariable Long id, @Valid @RequestBody InvestigateReq req) {
        return deviations.investigate(id, req);
    }

    @PostMapping("/deviations/{id}/close")
    @PreAuthorize(QUALITY)
    public DeviationView closeDeviation(@PathVariable Long id, @Valid @RequestBody CloseReq req) {
        return deviations.close(id, req, signature.verify(req.password()));
    }

    @PostMapping("/deviations/{id}/void")
    @PreAuthorize(QUALITY)
    public DeviationView voidDeviation(@PathVariable Long id, @Valid @RequestBody DeviationService.VoidReq req) {
        return deviations.voidDeviation(id, req, signature.verify(req.password()));
    }

    @PostMapping("/deviations/{id}/escalate")
    @PreAuthorize(QUALITY)
    public DeviationView escalateDeviation(@PathVariable Long id, @Valid @RequestBody DeviationService.EscalateReq req) {
        return deviations.escalateLevel(id, req);
    }

    @PostMapping("/deviations/{id}/extend")
    @PreAuthorize(QUALITY)
    public DeviationView extendDeviation(@PathVariable Long id, @Valid @RequestBody DeviationService.ExtendReq req) {
        return deviations.extendDeviation(id, req);
    }

    @PostMapping("/deviations/{id}/link-batches")
    @PreAuthorize(QUALITY)
    public DeviationView linkDeviationBatches(@PathVariable Long id, @Valid @RequestBody DeviationService.LinkBatchesReq req) {
        return deviations.linkBatches(id, req);
    }

    @GetMapping("/capas")
    public List<CapaView> capas() {
        return deviations.listCapas();
    }

    @GetMapping("/capas/{id}")
    public CapaView getCapa(@PathVariable Long id) {
        return deviations.getCapa(id);
    }

    @PostMapping("/capas")
    @PreAuthorize(QUALITY)
    public CapaView createCapa(@Valid @RequestBody CapaReq req) {
        return deviations.createCapa(req);
    }

    @PostMapping("/complaints/{complaintId}/capa")
    @PreAuthorize(QUALITY)
    public CapaView createCapaForComplaint(@PathVariable Long complaintId, @Valid @RequestBody CapaReq req) {
        return deviations.createCapaForComplaint(complaintId, req);
    }

    @PostMapping("/recalls/{recallId}/capa")
    @PreAuthorize(QUALITY)
    public CapaView createCapaForRecall(@PathVariable Long recallId, @Valid @RequestBody CapaReq req) {
        return deviations.createCapaForRecall(recallId, req);
    }

    @PostMapping("/capas/{id}/extend")
    @PreAuthorize(QUALITY)
    public CapaView extendCapa(@PathVariable Long id, @Valid @RequestBody DeviationService.ExtendReq req) {
        return deviations.extendCapa(id, req);
    }

    @PostMapping("/capas/{id}/done")
    @PreAuthorize(CAN_REPORT)
    public CapaView finishCapa(@PathVariable Long id, @Valid @RequestBody CapaDoneReq req) {
        return deviations.finishCapa(id, req);
    }

    @PostMapping("/capas/{id}/verify")
    @PreAuthorize(QUALITY)
    public CapaView verifyCapa(@PathVariable Long id, @Valid @RequestBody CapaVerifyReq req) {
        return deviations.verifyCapa(id, req, signature.verify(req.password()));
    }

    @GetMapping("/audits")
    public List<AuditView> audits() {
        return audits.list();
    }

    @GetMapping("/audit-partners")
    public List<PartnerRow> auditPartners() {
        return audits.partnerRows();
    }

    @PostMapping("/audits")
    @PreAuthorize(QUALITY)
    public AuditView createAudit(@Valid @RequestBody AuditReq req) {
        return audits.create(req, signature.verify(req.password()));
    }

    @GetMapping("/audit-plans")
    public List<SupplierAuditService.PlanView> auditPlans(@org.springframework.web.bind.annotation.RequestParam(required = false) Integer year) {
        return audits.listPlans(year);
    }

    @PostMapping("/audit-plans")
    @PreAuthorize(QUALITY)
    public SupplierAuditService.PlanView createAuditPlan(@Valid @RequestBody SupplierAuditService.PlanReq req) {
        return audits.createPlan(req);
    }

    @PostMapping("/audit-plans/{id}/complete")
    @PreAuthorize(QUALITY)
    public SupplierAuditService.PlanView completeAuditPlan(@PathVariable Long id, @RequestBody(required = false) PlanCompleteReq req) {
        return audits.completePlan(id, req == null ? null : req.auditId());
    }

    @PostMapping("/audit-plans/{id}/cancel")
    @PreAuthorize(QUALITY)
    public SupplierAuditService.PlanView cancelAuditPlan(@PathVariable Long id, @RequestBody(required = false) PlanCancelReq req) {
        return audits.cancelPlan(id, req == null ? null : req.reason());
    }

    @GetMapping("/retains")
    public List<SampleView> retains() {
        return retains.list();
    }

    @PostMapping("/retains/{id}/use")
    @PreAuthorize(QUALITY)
    public SampleView useRetain(@PathVariable Long id, @Valid @RequestBody UseReq req) {
        return retains.use(id, req);
    }

    @PostMapping("/retains/{id}/return")
    @PreAuthorize(QUALITY)
    public SampleView returnRetain(@PathVariable Long id, @Valid @RequestBody RetainService.ReturnReq req) {
        return retains.returnSample(id, req);
    }

    @PostMapping("/retains/{id}/transfer")
    @PreAuthorize(QUALITY)
    public SampleView transferRetain(@PathVariable Long id, @Valid @RequestBody RetainService.TransferReq req) {
        return retains.transferSite(id, req);
    }

    @PostMapping("/retains/{id}/request-destroy")
    @PreAuthorize(QUALITY)
    public SampleView requestDestroyRetain(@PathVariable Long id, @Valid @RequestBody RetainService.DestroyRequestReq req) {
        return retains.requestDestroy(id, req);
    }

    @PostMapping("/retains/{id}/confirm-destroy")
    @PreAuthorize(QUALITY)
    public SampleView confirmDestroyRetain(@PathVariable Long id, @Valid @RequestBody RetainService.DestroyConfirmReq req) {
        return retains.confirmDestroy(id, req, signature.verify(req.password()));
    }

    @PostMapping("/retains/{id}/destroy")
    @PreAuthorize(QUALITY)
    public SampleView destroyRetain(@PathVariable Long id, @Valid @RequestBody DestroyReq req) {
        return retains.destroy(id, req, signature.verify(req.password()));
    }

    // ---- 重大质量安全风险即时报告（主体责任规定第十一、十三条） ----

    @GetMapping("/major-risks")
    public List<MajorRiskService.RiskView> majorRisks() {
        return majorRisks.list();
    }

    @PostMapping("/major-risks")
    @PreAuthorize(QUALITY)
    public MajorRiskService.RiskView createMajorRisk(@Valid @RequestBody MajorRiskService.CreateReq req) {
        return majorRisks.create(req);
    }

    @PostMapping("/major-risks/{id}/decide")
    public MajorRiskService.RiskView decideMajorRisk(@PathVariable Long id, @Valid @RequestBody MajorRiskService.DecideReq req) {
        return majorRisks.decide(id, req);
    }

    @PostMapping("/major-risks/{id}/close")
    @PreAuthorize("hasRole('QSO')")
    public MajorRiskService.RiskView closeMajorRisk(@PathVariable Long id, @Valid @RequestBody MajorRiskService.CloseReq req) {
        return majorRisks.close(id, req);
    }

    // ---- 留样观察（检查要点第 16 项） ----

    /** 观察项目选项和观察周期（月）。 */
    @GetMapping("/retain-observation-options")
    public java.util.Map<String, Object> retainObservationOptions() {
        return java.util.Map.of("checks", retainObservations.checkOptions(), "intervalMonths", retainObservations.intervalMonths());
    }

    @PostMapping("/retain-observations")
    @PreAuthorize(QUALITY)
    public RetainObservationService.ObserveResult observeRetains(@Valid @RequestBody RetainObservationService.ObserveReq req) {
        return retainObservations.observe(req);
    }

    @PostMapping("/retains/{sampleId}/observations/{id}/void")
    @PreAuthorize(QUALITY)
    public RetainObservationService.ObservationView voidRetainObservation(@PathVariable Long sampleId, @PathVariable Long id,
                                                                          @Valid @RequestBody RetainObservationService.VoidReq req) {
        return retainObservations.voidObservation(sampleId, id, req);
    }

    // ---- 留样地点（检查要点第 15 项） ----

    @GetMapping("/retain-site-kinds")
    public List<RetainSiteService.Option> retainSiteKinds() {
        return retainSites.kinds();
    }

    @GetMapping("/retain-sites")
    public List<RetainSiteService.SiteView> retainSites() {
        return retainSites.list();
    }

    @PostMapping("/retain-sites")
    @PreAuthorize(QUALITY)
    public RetainSiteService.SiteView createRetainSite(@Valid @RequestBody RetainSiteService.SiteReq req) {
        return retainSites.create(req);
    }

    @org.springframework.web.bind.annotation.PutMapping("/retain-sites/{id}")
    @PreAuthorize(QUALITY)
    public RetainSiteService.SiteView updateRetainSite(@PathVariable Long id, @Valid @RequestBody RetainSiteService.SiteReq req) {
        return retainSites.update(id, req);
    }

    @PostMapping("/retain-sites/{id}/report")
    @PreAuthorize(QUALITY)
    public RetainSiteService.SiteView reportRetainSite(@PathVariable Long id, @Valid @RequestBody RetainSiteService.ReportReq req) {
        return retainSites.report(id, req);
    }

    @PostMapping("/retain-sites/{id}/void-report")
    @PreAuthorize(QUALITY)
    public RetainSiteService.SiteView voidRetainSiteReport(@PathVariable Long id, @Valid @RequestBody RetainSiteService.VoidReportReq req) {
        return retainSites.voidReport(id, req);
    }

    @PostMapping("/retain-sites/{id}/assign")
    @PreAuthorize(QUALITY)
    public RetainSiteService.SiteView assignRetainSite(@PathVariable Long id, @Valid @RequestBody RetainSiteService.AssignReq req) {
        return retainSites.assign(id, req);
    }
}
