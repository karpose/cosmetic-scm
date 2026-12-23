package com.cosmetic.scm.oemsupervision;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** 受托生产企业条件变化：内部岗位都能看；管理员、生产、采购、质量部登记，评估和恢复只给质量安全负责人。 */
@RestController
@RequestMapping("/api/oem-changes")
@RequiredArgsConstructor
public class OemChangeController {

    private static final String REGISTRARS = "hasAnyRole('ADMIN','PRODUCTION','PURCHASE','QA','QSO')";

    private final OemChangeService service;

    @GetMapping
    public OemChangeService.Overview overview() {
        return service.overview();
    }

    @GetMapping("/{id}")
    public OemChangeService.ChangeView get(@PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping
    @PreAuthorize(REGISTRARS)
    public OemChangeService.ChangeView create(@Valid @RequestBody OemChangeService.CreateReq req) {
        return service.create(req);
    }

    @PostMapping("/{id}/assess")
    @PreAuthorize("hasRole('QSO')")
    public OemChangeService.ChangeView assess(@PathVariable Long id, @Valid @RequestBody OemChangeService.AssessReq req) {
        return service.assess(id, req);
    }

    @PostMapping("/{id}/resume")
    @PreAuthorize("hasRole('QSO')")
    public OemChangeService.ChangeView resume(@PathVariable Long id, @Valid @RequestBody OemChangeService.ResumeReq req) {
        return service.resume(id, req);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemChangeService.ChangeView cancel(@PathVariable Long id, @Valid @RequestBody OemChangeService.CancelReq req) {
        return service.cancel(id, req);
    }
}
