package com.cosmetic.scm.approvedlist;

import java.util.List;

import com.cosmetic.scm.approvedlist.ApprovedMaterialService.ApproveReq;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.BatchSourceView;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.CheckView;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.EntryView;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.MakerReq;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.Overview;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.PrefillView;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.RegisterReq;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.RejectReq;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.RetireReq;
import com.cosmetic.scm.approvedlist.ApprovedMaterialService.RetireResult;
import com.cosmetic.scm.master.MasterImportService.ImportResult;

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

/** 合格物料供应商名录。内部岗位都能看；采购和质量部门登记，签批、退回、移出只给质量安全负责人。 */
@RestController
@RequestMapping("/api/approved-materials")
@RequiredArgsConstructor
public class ApprovedMaterialController {

    private static final String REGISTER = "hasAnyRole('MASTER_DATA','PURCHASE','QA','QSO')";
    private static final String QSO = "hasRole('QSO')";

    private final ApprovedMaterialService service;
    private final ApprovedMaterialImportService imports;

    @GetMapping
    public Overview overview() {
        return service.overview();
    }

    @GetMapping("/check")
    public List<CheckView> check(@RequestParam List<Long> supplierIds, @RequestParam List<Long> itemIds) {
        return service.check(supplierIds, itemIds);
    }

    @GetMapping("/prefill")
    public PrefillView prefill(@RequestParam Long itemId) {
        return service.prefill(itemId);
    }

    @GetMapping("/quarantine")
    public List<BatchSourceView> quarantine() {
        return service.quarantine();
    }

    @PostMapping("/import")
    @PreAuthorize(REGISTER)
    public ImportResult importRows(@Valid @RequestBody ApprovedMaterialImportService.ImportReq req) {
        return imports.importRows(req);
    }

    @PostMapping("/suppliers/{supplierId}")
    @PreAuthorize(REGISTER)
    public EntryView register(@PathVariable Long supplierId, @Valid @RequestBody RegisterReq req) {
        return service.register(supplierId, req);
    }

    @PostMapping("/approve")
    @PreAuthorize(QSO)
    public List<EntryView> approve(@Valid @RequestBody ApproveReq req) {
        return service.approve(req);
    }

    @PostMapping("/suppliers/{supplierId}/{id}/reject")
    @PreAuthorize(QSO)
    public EntryView reject(@PathVariable Long supplierId, @PathVariable Long id, @Valid @RequestBody RejectReq req) {
        return service.reject(supplierId, id, req);
    }

    @PostMapping("/suppliers/{supplierId}/{id}/retire")
    @PreAuthorize(QSO)
    public RetireResult retire(@PathVariable Long supplierId, @PathVariable Long id, @Valid @RequestBody RetireReq req) {
        return service.retire(supplierId, id, req);
    }

    @PostMapping("/batches/{batchId}/maker")
    @PreAuthorize("hasAnyRole('WAREHOUSE','QA','QSO')")
    public BatchSourceView recordMaker(@PathVariable Long batchId, @Valid @RequestBody MakerReq req) {
        return service.recordMaker(batchId, req);
    }
}
