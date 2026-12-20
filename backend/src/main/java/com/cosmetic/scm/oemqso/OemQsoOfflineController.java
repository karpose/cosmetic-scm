package com.cosmetic.scm.oemqso;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** 受托厂负责人审核的线下登记。路径带批次 id：写操作先锁批次，和上市放行互斥。 */
@RestController
@RequestMapping("/api/quality/batches/{batchId}/oem-qso-offline")
@RequiredArgsConstructor
public class OemQsoOfflineController {
    private final OemQsoService service;

    @GetMapping
    public List<OemQsoOffline> list(@PathVariable Long batchId) {
        return service.offlineList(batchId);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemQsoOffline register(@PathVariable Long batchId, @Valid @RequestBody OemQsoService.OfflineReq req) {
        return service.registerOffline(batchId, req);
    }

    @PostMapping("/{id}/void")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemQsoOffline invalidate(@PathVariable Long batchId, @PathVariable Long id,
                                    @Valid @RequestBody OemQsoService.VoidReq req) {
        return service.voidOffline(batchId, id, req);
    }
}
