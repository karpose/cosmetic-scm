package com.cosmetic.scm.qms;

import java.util.List;

import com.cosmetic.scm.qms.CauseCheckService.CheckView;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 有因启动自查：内部岗位都能看；启动、填写、提交、登记报告给 QA 和 QSO，批准、退回和解除控制只给 QSO。 */
@RestController
@RequestMapping("/api/qms/cause-checks")
@RequiredArgsConstructor
public class CauseCheckController {

    private static final String QUALITY = "hasAnyRole('QA','QSO')";
    private static final String QSO = "hasRole('QSO')";

    private final CauseCheckService checks;

    @GetMapping
    public List<CheckView> list() {
        return checks.list();
    }

    @GetMapping("/{id}")
    public CheckView get(@PathVariable Long id) {
        return checks.get(id);
    }

    @PostMapping
    @PreAuthorize(QUALITY)
    public CheckView create(@Valid @RequestBody CauseCheckService.CreateReq req) {
        return checks.create(req);
    }

    @PostMapping("/from-complaint/{complaintId}")
    @PreAuthorize(QUALITY)
    public CheckView createFromComplaint(@PathVariable Long complaintId, @Valid @RequestBody CauseCheckService.FromComplaintReq req) {
        return checks.createFromComplaint(complaintId, req);
    }

    @PostMapping("/{id}/complaints")
    @PreAuthorize(QUALITY)
    public CheckView link(@PathVariable Long id, @Valid @RequestBody CauseCheckService.LinkReq req) {
        return checks.link(id, req);
    }

    @PostMapping("/{id}/content")
    @PreAuthorize(QUALITY)
    public CheckView save(@PathVariable Long id, @Valid @RequestBody CauseCheckService.ContentReq req) {
        return checks.save(id, req);
    }

    @PostMapping("/{id}/capas")
    @PreAuthorize(QUALITY)
    public CheckView createCapa(@PathVariable Long id, @Valid @RequestBody CauseCheckService.CapaReq req) {
        return checks.createCapa(id, req);
    }

    @PostMapping("/{id}/submit")
    @PreAuthorize(QUALITY)
    public CheckView submit(@PathVariable Long id) {
        return checks.submit(id);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(QSO)
    public CheckView approve(@PathVariable Long id, @Valid @RequestBody CauseCheckService.SignReq req) {
        return checks.approve(id, req);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(QSO)
    public CheckView reject(@PathVariable Long id, @Valid @RequestBody CauseCheckService.NoteReq req) {
        return checks.reject(id, req);
    }

    @PostMapping("/{id}/rep-report")
    @PreAuthorize(QUALITY)
    public CheckView reportToRep(@PathVariable Long id, @Valid @RequestBody CauseCheckService.RepReq req) {
        return checks.reportToRep(id, req);
    }

    @PostMapping("/{id}/authority-report")
    @PreAuthorize(QUALITY)
    public CheckView reportToAuthority(@PathVariable Long id, @Valid @RequestBody CauseCheckService.AuthorityReq req) {
        return checks.reportToAuthority(id, req);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(QSO)
    public CheckView close(@PathVariable Long id, @Valid @RequestBody CauseCheckService.CloseReq req) {
        return checks.close(id, req);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(QUALITY)
    public CheckView cancel(@PathVariable Long id, @Valid @RequestBody CauseCheckService.NoteReq req) {
        return checks.cancel(id, req);
    }
}
