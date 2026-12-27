package com.cosmetic.scm.complaint;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.complaint.ComplaintService.CloseReq;
import com.cosmetic.scm.complaint.ComplaintService.ComplaintReq;
import com.cosmetic.scm.complaint.ComplaintService.ComplaintView;
import com.cosmetic.scm.complaint.ComplaintService.ReportReq;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 投诉：销售和质量人员都可登记和补充监测记录；调查由指定的处理人提交（服务里核对）；评价、上报和关闭由质量人员处理。 */
@RestController
@RequestMapping("/api/complaints")
@RequiredArgsConstructor
public class ComplaintController {

    private final ComplaintService complaints;
    private final SignatureService signature;
    private final VigilanceStaffService staff;

    @GetMapping
    public List<ComplaintView> list() {
        return complaints.list();
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','SALES','QA','QSO')")
    public ComplaintView create(@Valid @RequestBody ComplaintReq req) {
        return complaints.create(req);
    }

    @GetMapping("/staff")
    public VigilanceStaffService.Ledger staff() {
        return staff.ledger();
    }

    @PostMapping("/staff")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO')")
    public VigilanceStaffService.StaffView assignStaff(@Valid @RequestBody VigilanceStaffService.StaffReq req) {
        return staff.assign(req);
    }

    @PostMapping("/staff/{id}/end")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO')")
    public VigilanceStaffService.StaffView endStaff(@PathVariable Long id, @Valid @RequestBody VigilanceStaffService.EndReq req) {
        return staff.end(id, req);
    }

    @PostMapping("/{id}/assign")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO')")
    public ComplaintView assign(@PathVariable Long id, @Valid @RequestBody ComplaintService.AssignReq req) {
        return complaints.assign(id, req);
    }

    @PostMapping("/{id}/classify")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public ComplaintView classify(@PathVariable Long id, @Valid @RequestBody ComplaintService.ClassifyReq req) {
        return complaints.classify(id, req);
    }

    @PostMapping("/{id}/adverse-record")
    @PreAuthorize("hasAnyRole('ADMIN','SALES','QA','QSO')")
    public ComplaintView saveRecord(@PathVariable Long id, @Valid @RequestBody ComplaintService.AdverseReq req) {
        return complaints.saveRecord(id, req);
    }

    @PostMapping("/{id}/investigate")
    public ComplaintView investigate(@PathVariable Long id, @Valid @RequestBody ComplaintService.InvestigateReq req) {
        return complaints.investigate(id, req);
    }

    @PostMapping("/{id}/evaluate")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public ComplaintView evaluate(@PathVariable Long id, @Valid @RequestBody ComplaintService.EvaluateReq req) {
        return complaints.evaluate(id, req);
    }

    @PostMapping("/{id}/report")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public ComplaintView report(@PathVariable Long id, @Valid @RequestBody ReportReq req) {
        return complaints.report(id, req);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public ComplaintView close(@PathVariable Long id, @Valid @RequestBody CloseReq req) {
        return complaints.close(id, req, signature.verify(req.password()));
    }

    @PostMapping("/{id}/void")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public ComplaintView voidComplaint(@PathVariable Long id, @Valid @RequestBody ComplaintService.VoidReq req) {
        return complaints.voidComplaint(id, req, signature.verify(req.password()));
    }
}
