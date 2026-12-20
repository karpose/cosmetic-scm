package com.cosmetic.scm.batchfix;

import java.time.LocalDate;
import java.util.List;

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

@RestController
@RequestMapping("/api/batch-corrections")
@RequiredArgsConstructor
public class BatchCorrectionController {
    private final BatchCorrectionRepository repository;
    private final BatchCorrectionService service;

    @GetMapping
    public List<BatchCorrectionRepository.Row> list(@RequestParam(required = false) Long batchId) {
        return batchId == null ? repository.listAll() : repository.history(batchId);
    }

    @GetMapping("/{batchId}/impact")
    public BatchCorrectionService.Impact impact(@PathVariable Long batchId,
            @RequestParam(required = false) LocalDate mfgDate, @RequestParam(required = false) LocalDate expDate) {
        return service.impact(batchId, mfgDate, expDate);
    }

    @PostMapping("/{batchId}")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public BatchCorrection submit(@PathVariable Long batchId, @Valid @RequestBody BatchCorrectionService.Request req) {
        return service.submit(batchId, req);
    }

    @PostMapping("/{batchId}/{id}/approve")
    @PreAuthorize("hasRole('QSO')")
    public BatchCorrection approve(@PathVariable Long batchId, @PathVariable Long id,
                                   @Valid @RequestBody BatchCorrectionService.Approval req) {
        return service.approve(batchId, id, req);
    }

    @PostMapping("/{batchId}/{id}/reject")
    @PreAuthorize("hasRole('QSO')")
    public BatchCorrection reject(@PathVariable Long batchId, @PathVariable Long id,
                                  @Valid @RequestBody BatchCorrectionService.Rejection req) {
        return service.reject(batchId, id, req);
    }

    @PostMapping("/{batchId}/{id}/withdraw")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public BatchCorrection withdraw(@PathVariable Long batchId, @PathVariable Long id) {
        return service.withdraw(batchId, id);
    }
}
