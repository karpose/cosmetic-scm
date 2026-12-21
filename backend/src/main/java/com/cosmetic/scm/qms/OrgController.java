package com.cosmetic.scm.qms;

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

/** 组织机构和质量安全责任制：内部岗位都能看；法定代表人和授权委托给管理员；部门和职责给管理员、质量安全负责人。 */
@RestController
@RequestMapping("/api/org")
@RequiredArgsConstructor
public class OrgController {

    private final OrgService org;

    @GetMapping
    public OrgService.Overview overview() {
        return org.overview();
    }

    @PostMapping("/legal-reps")
    @PreAuthorize("hasRole('ADMIN')")
    public OrgService.RepView registerRep(@Valid @RequestBody OrgService.RepReq req) {
        return org.registerRep(req);
    }

    @PostMapping("/legal-reps/{id}/end")
    @PreAuthorize("hasRole('ADMIN')")
    public OrgService.RepView endRep(@PathVariable Long id, @Valid @RequestBody OrgService.NoteReq req) {
        return org.endRep(id, req);
    }

    @PostMapping("/proxies")
    @PreAuthorize("hasRole('ADMIN')")
    public OrgService.ProxyView registerProxy(@Valid @RequestBody OrgService.ProxyReq req) {
        return org.registerProxy(req);
    }

    @PostMapping("/proxies/{id}/revoke")
    @PreAuthorize("hasRole('ADMIN')")
    public OrgService.ProxyView revokeProxy(@PathVariable Long id, @Valid @RequestBody OrgService.NoteReq req) {
        return org.revokeProxy(id, req);
    }

    @PostMapping("/departments")
    @PreAuthorize("hasAnyRole('ADMIN','QSO')")
    public OrgService.DeptView createDept(@Valid @RequestBody OrgService.DeptReq req) {
        return org.createDept(req);
    }

    @PutMapping("/departments/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','QSO')")
    public OrgService.DeptView updateDept(@PathVariable Long id, @Valid @RequestBody OrgService.DeptReq req) {
        return org.updateDept(id, req);
    }
}
