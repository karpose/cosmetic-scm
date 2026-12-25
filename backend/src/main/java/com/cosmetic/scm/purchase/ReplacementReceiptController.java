package com.cosmetic.scm.purchase;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 供应商换货到货：仓库或采购收货。 */
@RestController
@RequestMapping("/api/supplier-returns")
@RequiredArgsConstructor
public class ReplacementReceiptController {

    private static final String RECEIVER = "hasAnyRole('ADMIN','PURCHASE','WAREHOUSE')";

    private final ReplacementReceiptService receipts;

    @GetMapping("/{id}/replacement/warnings")
    @PreAuthorize(RECEIVER)
    public List<String> warnings(@PathVariable Long id) {
        return receipts.warnings(id);
    }

    @PostMapping("/{id}/replacement/receipts")
    @PreAuthorize(RECEIVER)
    public Map<String, String> receive(@PathVariable Long id, @Valid @RequestBody ReplacementReceiptService.ReceiveReq req) {
        return Map.of("batchNo", receipts.receive(id, req));
    }
}
