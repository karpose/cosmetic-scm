package com.cosmetic.scm.purchase;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/receipt-checks")
@RequiredArgsConstructor
public class ReceiptCheckController {

    private final ReceiptCheckService checks;

    @GetMapping
    public List<ReceiptCheckService.RowView> list() {
        return checks.list();
    }

    @GetMapping("/batches/{batchId}")
    public ReceiptCheckService.DetailView detail(@PathVariable Long batchId) {
        return checks.detail(batchId);
    }

    @PostMapping("/batches/{batchId}")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','WAREHOUSE','QA','QSO')")
    public ReceiptCheckService.DetailView register(@PathVariable Long batchId, @Valid @RequestBody ReceiptCheckService.RegisterReq req) {
        return checks.register(batchId, req);
    }
}
