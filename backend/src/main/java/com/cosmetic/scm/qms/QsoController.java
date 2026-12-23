package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.util.List;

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

/** 质量安全负责人：内部岗位都能看（书面报告只给管理层和质量部，见 QsoReportAccess）；任职登记、生效、离任给管理员；授权、撤销、监督记录给质量安全负责人（服务层再核对是不是现任）。 */
@RestController
@RequestMapping("/api/qso")
@RequiredArgsConstructor
public class QsoController {

    private final QsoService qso;
    private final QsoReportService reports;
    private final DeptAssessmentService deptAssessments;
    private final QsoEvaluationService evaluations;

    @GetMapping
    public QsoService.Overview overview() {
        return qso.overview();
    }

    @PostMapping("/appointments")
    @PreAuthorize("hasRole('ADMIN')")
    public QsoService.AppointmentView appoint(@Valid @RequestBody QsoService.AppointReq req) {
        return qso.appoint(req);
    }

    @PostMapping("/appointments/{id}/activate")
    @PreAuthorize("hasRole('ADMIN')")
    public QsoService.AppointmentView activate(@PathVariable Long id, @Valid @RequestBody QsoService.PasswordReq req) {
        return qso.activate(id, req);
    }

    @PostMapping("/appointments/{id}/end")
    @PreAuthorize("hasRole('ADMIN')")
    public QsoService.AppointmentView end(@PathVariable Long id, @Valid @RequestBody QsoService.NoteReq req) {
        return qso.endAppointment(id, req);
    }

    @PostMapping("/delegations")
    @PreAuthorize("hasRole('QSO')")
    public QsoService.DelegationView delegate(@Valid @RequestBody QsoService.DelegateReq req) {
        return qso.delegate(req);
    }

    @PostMapping("/delegations/{id}/revoke")
    @PreAuthorize("hasRole('QSO')")
    public QsoService.DelegationView revoke(@PathVariable Long id, @Valid @RequestBody QsoService.NoteReq req) {
        return qso.revoke(id, req);
    }

    @PostMapping("/delegations/{id}/consent")
    @PreAuthorize("hasRole('QSO')")
    public QsoService.DelegationView consent(@PathVariable Long id, @Valid @RequestBody QsoService.ConsentReq req) {
        return qso.recordConsent(id, req);
    }

    @PostMapping("/delegations/{id}/reviews")
    @PreAuthorize("hasRole('QSO')")
    public QsoService.DelegationView review(@PathVariable Long id, @Valid @RequestBody QsoService.ReviewReq req) {
        return qso.review(id, req);
    }

    @GetMapping("/reports")
    public QsoReportService.Ledger reports() {
        return reports.ledger();
    }

    @GetMapping("/reports/facts")
    public List<String> reportFacts(@RequestParam LocalDate from, @RequestParam LocalDate to) {
        return reports.facts(from, to);
    }

    @GetMapping("/reports/{id}")
    public QsoReportService.ReportView report(@PathVariable Long id) {
        return reports.get(id);
    }

    @PostMapping("/reports")
    @PreAuthorize("hasRole('QSO')")
    public QsoReportService.ReportView submitReport(@Valid @RequestBody QsoReportService.SubmitReq req) {
        return reports.submit(req);
    }

    /** 法定代表人的账号可以是任何内部岗位，是不是本人由服务层核对。 */
    @PostMapping("/reports/{id}/sign")
    public QsoReportService.ReportView signReport(@PathVariable Long id, @Valid @RequestBody QsoReportService.SignReq req) {
        return reports.sign(id, req);
    }

    @PostMapping("/reports/{id}/receipt")
    @PreAuthorize("hasAnyRole('ADMIN','QSO')")
    public QsoReportService.ReportView registerReceipt(@PathVariable Long id, @Valid @RequestBody QsoReportService.ReceiptReq req) {
        return reports.registerReceipt(id, req);
    }

    @PostMapping("/reports/{id}/void")
    @PreAuthorize("hasAnyRole('ADMIN','QSO')")
    public QsoReportService.ReportView voidReport(@PathVariable Long id, @Valid @RequestBody QsoReportService.VoidReq req) {
        return reports.voidReport(id, req);
    }

    @GetMapping("/dept-assessments")
    public DeptAssessmentService.Ledger deptAssessments() {
        return deptAssessments.ledger();
    }

    @GetMapping("/dept-assessments/{id}")
    public DeptAssessmentService.AssessmentView deptAssessment(@PathVariable Long id) {
        return deptAssessments.get(id);
    }

    @PostMapping("/dept-assessments")
    @PreAuthorize("hasRole('QSO')")
    public DeptAssessmentService.AssessmentView submitDeptAssessment(@Valid @RequestBody DeptAssessmentService.SubmitReq req) {
        return deptAssessments.submit(req);
    }

    /** 是不是法定代表人本人由服务层核对。 */
    @PostMapping("/dept-assessments/{id}/sign")
    public DeptAssessmentService.AssessmentView signDeptAssessment(@PathVariable Long id, @Valid @RequestBody QsoReportService.SignReq req) {
        return deptAssessments.sign(id, req);
    }

    @PostMapping("/dept-assessments/{id}/receipt")
    @PreAuthorize("hasAnyRole('ADMIN','QSO')")
    public DeptAssessmentService.AssessmentView registerDeptAssessmentReceipt(@PathVariable Long id, @Valid @RequestBody QsoReportService.ReceiptReq req) {
        return deptAssessments.registerReceipt(id, req);
    }

    @PostMapping("/dept-assessments/{id}/void")
    @PreAuthorize("hasAnyRole('ADMIN','QSO')")
    public DeptAssessmentService.AssessmentView voidDeptAssessment(@PathVariable Long id, @Valid @RequestBody QsoReportService.VoidReq req) {
        return deptAssessments.voidAssessment(id, req);
    }

    @GetMapping("/evaluations")
    public QsoEvaluationService.Ledger evaluations() {
        return evaluations.ledger();
    }

    @PostMapping("/evaluations")
    @PreAuthorize("hasRole('ADMIN')")
    public QsoEvaluationService.EvaluationView evaluate(@Valid @RequestBody QsoEvaluationService.EvaluateReq req) {
        return evaluations.register(req);
    }

    @PostMapping("/evaluations/{id}/void")
    @PreAuthorize("hasRole('ADMIN')")
    public QsoEvaluationService.EvaluationView voidEvaluation(@PathVariable Long id, @Valid @RequestBody QsoEvaluationService.VoidReq req) {
        return evaluations.voidEvaluation(id, req);
    }
}
