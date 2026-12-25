package com.cosmetic.scm.supplierfile;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.master.MasterLookup;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 物料供应商的合同、证照、条件变化。内部岗位都能看；签批合同给质量安全负责人，评估变化、作废证照给质量部门。 */
@RestController
@RequestMapping("/api/supplier-files")
@RequiredArgsConstructor
public class SupplierFileController {

    private static final String EDITORS = "hasAnyRole('ADMIN','PURCHASE','QA','QSO')";
    private static final String QUALITY = "hasAnyRole('QA','QSO')";
    private static final String QSO = "hasRole('QSO')";

    private final SupplierContractService contracts;
    private final SupplierLicenseService licenses;
    private final SupplierChangeService changes;
    private final SupplierFiles files;
    private final MasterLookup lookup;

    /** 新建采购单时选了供应商就核对。 */
    @GetMapping("/check")
    public SupplierFiles.OrderCheck check(@RequestParam Long supplierId) {
        return files.forOrder(lookup.partner(supplierId));
    }

    @GetMapping("/contracts")
    public SupplierContractService.Overview contracts() {
        return contracts.overview();
    }

    @PostMapping("/contracts")
    @PreAuthorize(EDITORS)
    public SupplierContractService.ContractView createContract(@Valid @RequestBody SupplierContractService.SaveReq req) {
        return contracts.create(req);
    }

    @PutMapping("/contracts/{id}")
    @PreAuthorize(EDITORS)
    public SupplierContractService.ContractView updateContract(@PathVariable Long id, @Valid @RequestBody SupplierContractService.SaveReq req) {
        return contracts.update(id, req);
    }

    @PostMapping("/contracts/{id}/submit")
    @PreAuthorize(EDITORS)
    public SupplierContractService.ContractView submitContract(@PathVariable Long id) {
        return contracts.submit(id);
    }

    @PostMapping("/contracts/{id}/approve")
    @PreAuthorize(QSO)
    public SupplierContractService.ContractView approveContract(@PathVariable Long id, @Valid @RequestBody SupplierContractService.ApproveReq req) {
        return contracts.approve(id, req);
    }

    @PostMapping("/contracts/{id}/reject")
    @PreAuthorize(QSO)
    public SupplierContractService.ContractView rejectContract(@PathVariable Long id, @Valid @RequestBody SupplierContractService.NoteReq req) {
        return contracts.reject(id, req);
    }

    @PostMapping("/contracts/{id}/terminate")
    @PreAuthorize("hasAnyRole('PURCHASE','QSO')")
    public SupplierContractService.ContractView terminateContract(@PathVariable Long id, @Valid @RequestBody SupplierContractService.NoteReq req) {
        return contracts.terminate(id, req);
    }

    @PostMapping("/contracts/{id}/void")
    @PreAuthorize(EDITORS)
    public SupplierContractService.ContractView voidContract(@PathVariable Long id, @Valid @RequestBody SupplierContractService.NoteReq req) {
        return contracts.voidDraft(id, req);
    }

    @GetMapping("/licenses")
    public SupplierLicenseService.Overview licenses() {
        return licenses.overview();
    }

    @PostMapping("/licenses")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','PURCHASE','QA','QSO')")
    public SupplierLicenseService.LicenseView createLicense(@Valid @RequestBody SupplierLicenseService.CreateReq req) {
        return licenses.create(req);
    }

    @PostMapping("/licenses/{id}/renew")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','PURCHASE','QA','QSO')")
    public SupplierLicenseService.LicenseView renewLicense(@PathVariable Long id, @Valid @RequestBody SupplierLicenseService.RenewReq req) {
        return licenses.renew(id, req);
    }

    @PostMapping("/licenses/{id}/void")
    @PreAuthorize(QUALITY)
    public SupplierLicenseService.LicenseView voidLicense(@PathVariable Long id, @Valid @RequestBody SupplierLicenseService.VoidReq req) {
        return licenses.voidLicense(id, req);
    }

    @GetMapping("/changes")
    public SupplierChangeService.Overview changes() {
        return changes.overview();
    }

    @PostMapping("/changes")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','WAREHOUSE','QA','QSO')")
    public SupplierChangeService.ChangeView createChange(@Valid @RequestBody SupplierChangeService.CreateReq req) {
        return changes.create(req);
    }

    @PostMapping("/changes/{id}/assess")
    @PreAuthorize(QUALITY)
    public SupplierChangeService.ChangeView assessChange(@PathVariable Long id, @Valid @RequestBody SupplierChangeService.AssessReq req) {
        return changes.assess(id, req);
    }

    @PostMapping("/changes/{id}/cancel")
    @PreAuthorize(QUALITY)
    public SupplierChangeService.ChangeView cancelChange(@PathVariable Long id, @Valid @RequestBody SupplierChangeService.CancelReq req) {
        return changes.cancel(id, req);
    }
}
