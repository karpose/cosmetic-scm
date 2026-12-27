package com.cosmetic.scm.plm;

import com.cosmetic.scm.master.MasterImportService.ImportResult;
import com.cosmetic.scm.plm.RawMaterialImportService.ImportReq;
import com.cosmetic.scm.plm.RawMaterialService.ApproveReq;
import com.cosmetic.scm.plm.RawMaterialService.FilingNoteReq;
import com.cosmetic.scm.plm.RawMaterialService.NoteReq;
import com.cosmetic.scm.plm.RawMaterialService.Overview;
import com.cosmetic.scm.plm.RawMaterialService.ProfileView;
import com.cosmetic.scm.plm.RawMaterialService.RegisterReq;
import com.cosmetic.scm.plm.RawMaterialService.RetireReq;
import com.cosmetic.scm.security.FormulaAccess;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 原料资料。组成属于配方信息，不给销售和只读账号看；签批、退回、停用只给质量安全负责人。 */
@RestController
@RequestMapping("/api/raw-materials")
@RequiredArgsConstructor
public class RawMaterialController {

    private static final String QSO = "hasRole('QSO')";

    private final RawMaterialService service;
    private final RawMaterialImportService imports;

    @PostMapping("/import")
    @PreAuthorize("hasAnyRole('MASTER_DATA','PURCHASE','QA','QSO','RD','RA')")
    public ImportResult importRows(@Valid @RequestBody ImportReq req) {
        return imports.importRows(req);
    }

    @GetMapping
    public Overview overview() {
        FormulaAccess.require();
        return service.overview();
    }

    @PostMapping("/{itemId}/profiles")
    @PreAuthorize("hasAnyRole('MASTER_DATA','PURCHASE','QA','QSO','RD','RA')")
    public ProfileView register(@PathVariable Long itemId, @Valid @RequestBody RegisterReq req) {
        return service.register(itemId, req);
    }

    @PostMapping("/{itemId}/profiles/{id}/approve")
    @PreAuthorize(QSO)
    public ProfileView approve(@PathVariable Long itemId, @PathVariable Long id, @Valid @RequestBody ApproveReq req) {
        return service.approve(itemId, id, req);
    }

    @PostMapping("/{itemId}/profiles/{id}/reject")
    @PreAuthorize(QSO)
    public ProfileView reject(@PathVariable Long itemId, @PathVariable Long id, @Valid @RequestBody NoteReq req) {
        return service.reject(itemId, id, req);
    }

    @PostMapping("/{itemId}/profiles/{id}/retire")
    @PreAuthorize(QSO)
    public ProfileView retire(@PathVariable Long itemId, @PathVariable Long id, @Valid @RequestBody RetireReq req) {
        return service.retire(itemId, id, req);
    }

    @PostMapping("/{itemId}/profiles/{id}/filing")
    @PreAuthorize("hasAnyRole('QA','QSO','RA')")
    public ProfileView recordFiling(@PathVariable Long itemId, @PathVariable Long id, @Valid @RequestBody FilingNoteReq req) {
        return service.recordFiling(itemId, id, req);
    }
}
