package com.cosmetic.scm.storage;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cosmetic.scm.domain.StockCheckScope;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** 在库定期检查：内部岗位都能看；管理员、仓库、质量检验、质量安全负责人登记，作废只给质量检验、质量安全负责人。 */
@RestController
@RequestMapping("/api/stock-checks")
@RequiredArgsConstructor
public class StockCheckController {

    private final StockCheckService service;

    @GetMapping
    public StockCheckService.Overview overview() {
        return service.overview();
    }

    @GetMapping("/{id}")
    public StockCheckService.CheckView detail(@PathVariable Long id) {
        return service.detail(id);
    }

    @GetMapping("/warehouses/{warehouseId}/batches")
    public List<StockCheckService.BatchRow> batches(@PathVariable Long warehouseId,
                                                    @RequestParam(defaultValue = "FG") StockCheckScope scope) {
        return service.batches(warehouseId, scope);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','WAREHOUSE','QA','QSO')")
    public StockCheckService.CheckView create(@Valid @RequestBody StockCheckService.CreateReq req) {
        return service.create(req);
    }

    @PostMapping("/{id}/void")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public StockCheckService.CheckView voidCheck(@PathVariable Long id, @Valid @RequestBody StockCheckService.VoidReq req) {
        return service.voidCheck(id, req);
    }
}
