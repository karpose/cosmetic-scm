package com.cosmetic.scm.qms;

import com.cosmetic.scm.qms.RecordManagementService.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/qms/records")
@PreAuthorize("hasAnyRole('ADMIN','QSO')")
@RequiredArgsConstructor
public class RecordManagementController {
    private final RecordManagementService service;

    @GetMapping
    public Ledger ledger(@RequestParam(required = false) Integer year) {
        return service.ledger(year);
    }

    @PostMapping("/reviews")
    public AccessReview review(@Valid @RequestBody ReviewReq req) {
        return service.review(req);
    }

    @PostMapping("/drills")
    public BackupDrill drill(@Valid @RequestBody DrillReq req) {
        return service.drill(req);
    }

    @PostMapping("/reviews/{id}/void")
    public void voidReview(@PathVariable Long id, @Valid @RequestBody VoidReq req) {
        service.voidReview(id, req);
    }

    @PostMapping("/drills/{id}/void")
    public void voidDrill(@PathVariable Long id, @Valid @RequestBody VoidReq req) {
        service.voidDrill(id, req);
    }

    @PostMapping("/audit-reviews")
    public AuditLogReview createAuditReview(@Valid @RequestBody AuditReviewReq req) {
        return service.createAuditReview(req);
    }
}
