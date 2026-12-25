package com.cosmetic.scm.production;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.security.FormulaAccess;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 受托厂手里的物料。发料数量除以计划数量就是每件用量，所以按配方权限看。 */
@RestController
@RequestMapping("/api/oem-materials")
@RequiredArgsConstructor
public class OemMaterialController {

    private final OemMaterialService materials;
    private final OemReceiptService receipts;
    private final OemCountService counts;
    private final OemDisposalService disposals;
    private final SignatureService signature;

    @GetMapping
    public OemMaterialService.Overview overview() {
        FormulaAccess.require();
        return materials.overview();
    }

    /** 登记受托厂的线下签收。 */
    @PostMapping("/receipts/{moId}")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE','QA','QSO')")
    public OemMaterialService.Overview signOffline(@PathVariable Long moId, @Valid @RequestBody OemReceiptService.OfflineReq req) {
        receipts.signOffline(moId, req);
        return materials.overview();
    }

    @PostMapping("/receipts/{moId}/{receiptId}/resolve")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemMaterialService.Overview resolveReceipt(@PathVariable Long moId, @PathVariable Long receiptId, @Valid @RequestBody OemReceiptService.ResolveReq req) {
        receipts.resolve(moId, receiptId, req, signature.verify(req.password()));
        return materials.overview();
    }

    /** 登记线下盘点表。 */
    @PostMapping("/counts")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE','QA','QSO')")
    public OemMaterialService.Overview count(@Valid @RequestBody OemCountService.CountReq req) {
        counts.submitOffline(req);
        return materials.overview();
    }

    @PostMapping("/counts/{id}/resolve")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemMaterialService.Overview resolveCount(@PathVariable Long id, @Valid @RequestBody OemCountService.ResolveReq req) {
        counts.resolve(id, req, signature.verify(req.password()));
        return materials.overview();
    }

    @PostMapping("/returns")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE')")
    public OemMaterialService.Overview returnToOwn(@Valid @RequestBody OemDisposalService.ReturnReq req) {
        disposals.returnToOwn(req);
        return materials.overview();
    }

    @PostMapping("/destroys")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemMaterialService.Overview destroy(@Valid @RequestBody OemDisposalService.DestroyReq req) {
        disposals.destroy(req, signature.verify(req.password()));
        return materials.overview();
    }
}
