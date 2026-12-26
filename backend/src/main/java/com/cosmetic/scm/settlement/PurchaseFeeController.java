package com.cosmetic.scm.settlement;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.settlement.PurchaseFeeService.ApproveReq;
import com.cosmetic.scm.settlement.PurchaseFeeService.CancelReq;
import com.cosmetic.scm.settlement.PurchaseFeeService.CreateReq;
import com.cosmetic.scm.settlement.PurchaseFeeService.FeeView;
import com.cosmetic.scm.settlement.PurchaseFeeService.OrderOption;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 采购杂费：采购或财务登记，另一位财务签批。金额只给采购和财务看。 */
@RestController
@RequestMapping("/api/purchase-fees")
@RequiredArgsConstructor
public class PurchaseFeeController {

    private static final String READ = "hasAnyRole('ADMIN','PURCHASE','FINANCE')";
    private static final String FINANCE = "hasAnyRole('ADMIN','FINANCE')";

    private final PurchaseFeeService fees;

    @GetMapping
    @PreAuthorize(READ)
    public List<FeeView> list() {
        return fees.list();
    }

    @GetMapping("/orders")
    @PreAuthorize(READ)
    public List<OrderOption> orders(@RequestParam Long partnerId, @RequestParam(required = false) String keyword) {
        return fees.orders(partnerId, keyword);
    }

    @PostMapping
    @PreAuthorize(READ)
    public FeeView create(@Valid @RequestBody CreateReq req) {
        return fees.create(req);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(FINANCE)
    public FeeView approve(@PathVariable Long id, @Valid @RequestBody ApproveReq req) {
        return fees.approve(id, req);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(READ)
    public FeeView cancel(@PathVariable Long id, @Valid @RequestBody CancelReq req) {
        return fees.cancel(id, req);
    }
}
