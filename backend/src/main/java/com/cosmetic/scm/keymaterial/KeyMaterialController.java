package com.cosmetic.scm.keymaterial;

import java.util.List;

import com.cosmetic.scm.keymaterial.KeyMaterialService.ApproveReq;
import com.cosmetic.scm.keymaterial.KeyMaterialService.EntryView;
import com.cosmetic.scm.keymaterial.KeyMaterialService.Overview;
import com.cosmetic.scm.keymaterial.KeyMaterialService.RegisterReq;
import com.cosmetic.scm.keymaterial.KeyMaterialService.RejectReq;
import com.cosmetic.scm.keymaterial.KeyMaterialService.RetireReq;
import com.cosmetic.scm.keymaterial.RawSampleService.BatchCheck;
import com.cosmetic.scm.keymaterial.RawSampleService.DestroyReq;
import com.cosmetic.scm.keymaterial.RawSampleService.Ledger;
import com.cosmetic.scm.keymaterial.RawSampleService.SampleView;
import com.cosmetic.scm.keymaterial.RawSampleService.TakeReq;
import com.cosmetic.scm.keymaterial.RawSampleService.UseReq;
import com.cosmetic.scm.keymaterial.RawSampleService.VoidReq;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 关键原料目录和留样。内部岗位都能看；目录由质量部门登记、质量安全负责人签批，留样由质量部门登记。 */
@RestController
@RequestMapping("/api/key-materials")
@RequiredArgsConstructor
public class KeyMaterialController {

    private static final String QUALITY = "hasAnyRole('QA','QSO')";
    private static final String QSO = "hasRole('QSO')";

    private final KeyMaterialService service;
    private final RawSampleService samples;

    @GetMapping
    public Overview overview() {
        return service.overview();
    }

    @PostMapping("/items/{itemId}")
    @PreAuthorize(QUALITY)
    public EntryView register(@PathVariable Long itemId, @Valid @RequestBody RegisterReq req) {
        return service.register(itemId, req);
    }

    @PostMapping("/approve")
    @PreAuthorize(QSO)
    public List<EntryView> approve(@Valid @RequestBody ApproveReq req) {
        return service.approve(req);
    }

    @PostMapping("/items/{itemId}/{id}/reject")
    @PreAuthorize(QSO)
    public EntryView reject(@PathVariable Long itemId, @PathVariable Long id, @Valid @RequestBody RejectReq req) {
        return service.reject(itemId, id, req);
    }

    @PostMapping("/items/{itemId}/{id}/retire")
    @PreAuthorize(QSO)
    public EntryView retire(@PathVariable Long itemId, @PathVariable Long id, @Valid @RequestBody RetireReq req) {
        return service.retire(itemId, id, req);
    }

    @GetMapping("/samples")
    public Ledger ledger() {
        return samples.ledger();
    }

    @GetMapping("/batches/{batchId}")
    public BatchCheck check(@PathVariable Long batchId) {
        return samples.check(batchId);
    }

    @PostMapping("/batches/{batchId}/samples")
    @PreAuthorize(QUALITY)
    public BatchCheck take(@PathVariable Long batchId, @Valid @RequestBody TakeReq req) {
        return samples.take(batchId, req);
    }

    @PostMapping("/batches/{batchId}/samples/{id}/use")
    @PreAuthorize(QUALITY)
    public SampleView use(@PathVariable Long batchId, @PathVariable Long id, @Valid @RequestBody UseReq req) {
        return samples.use(batchId, id, req);
    }

    @PostMapping("/batches/{batchId}/samples/{id}/destroy")
    @PreAuthorize(QUALITY)
    public SampleView destroy(@PathVariable Long batchId, @PathVariable Long id, @Valid @RequestBody DestroyReq req) {
        return samples.destroy(batchId, id, req);
    }

    @PostMapping("/batches/{batchId}/samples/{id}/void")
    @PreAuthorize(QUALITY)
    public SampleView voidSample(@PathVariable Long batchId, @PathVariable Long id, @Valid @RequestBody VoidReq req) {
        return samples.voidSample(batchId, id, req);
    }
}
