package com.cosmetic.scm.sourcing;

import java.util.List;

import com.cosmetic.scm.master.MasterImportService.ImportResult;
import com.cosmetic.scm.sourcing.SupplyTermService.ImportReq;
import com.cosmetic.scm.sourcing.SupplyTermService.TermReq;
import com.cosmetic.scm.sourcing.SupplyTermService.TermRow;
import com.cosmetic.scm.sourcing.SupplyTermService.TermView;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 采购周期、起订量和订货倍数。不含价格，内部岗位都能看；供应商的由采购登记，生产方的采购和生产都能登记。 */
@RestController
@RequestMapping("/api/supply-terms")
@RequiredArgsConstructor
public class SupplyTermController {

    private static final String WRITE = "hasAnyRole('ADMIN','PURCHASE','PRODUCTION')";

    private final SupplyTermService service;

    @GetMapping
    public List<TermRow> list() {
        return service.list();
    }

    @GetMapping("/lookup")
    public List<TermView> lookup(@RequestParam List<Long> itemIds) {
        return service.lookup(itemIds);
    }

    @PutMapping("/{partnerId}/{itemId}")
    @PreAuthorize(WRITE)
    public TermRow save(@PathVariable Long partnerId, @PathVariable Long itemId, @Valid @RequestBody TermReq req) {
        return service.save(partnerId, itemId, req);
    }

    @DeleteMapping("/{partnerId}/{itemId}")
    @PreAuthorize(WRITE)
    public void remove(@PathVariable Long partnerId, @PathVariable Long itemId) {
        service.remove(partnerId, itemId);
    }

    @PostMapping("/import")
    @PreAuthorize(WRITE)
    public ImportResult importRows(@Valid @RequestBody ImportReq req) {
        return service.importRows(req);
    }
}
