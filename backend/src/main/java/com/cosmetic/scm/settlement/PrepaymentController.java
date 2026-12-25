package com.cosmetic.scm.settlement;

import java.util.List;

import com.cosmetic.scm.settlement.PrepaymentService.ApproveReq;
import com.cosmetic.scm.settlement.PrepaymentService.CancelReq;
import com.cosmetic.scm.settlement.PrepaymentService.CreateReq;
import com.cosmetic.scm.settlement.PrepaymentService.OffsetOption;
import com.cosmetic.scm.settlement.PrepaymentService.OffsetReq;
import com.cosmetic.scm.settlement.PrepaymentService.OrderOption;
import com.cosmetic.scm.settlement.PrepaymentService.PayReq;
import com.cosmetic.scm.settlement.PrepaymentService.PrepaymentView;
import com.cosmetic.scm.settlement.PrepaymentService.RefundReq;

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

/** 预付款：采购申请，财务签批、登记付款和退回、抵扣。金额只给采购和财务看。 */
@RestController
@RequestMapping("/api/prepayments")
@RequiredArgsConstructor
public class PrepaymentController {

    private static final String READ = "hasAnyRole('ADMIN','PURCHASE','FINANCE')";
    private static final String FINANCE = "hasAnyRole('ADMIN','FINANCE')";

    private final PrepaymentService prepayments;

    @GetMapping
    @PreAuthorize(READ)
    public List<PrepaymentView> list() {
        return prepayments.list();
    }

    @GetMapping("/orders")
    @PreAuthorize(READ)
    public List<OrderOption> orders(@RequestParam Long partnerId) {
        return prepayments.orders(partnerId);
    }

    @PostMapping
    @PreAuthorize(READ)
    public PrepaymentView create(@Valid @RequestBody CreateReq req) {
        return prepayments.create(req);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(FINANCE)
    public PrepaymentView approve(@PathVariable Long id, @Valid @RequestBody ApproveReq req) {
        return prepayments.approve(id, req);
    }

    @PostMapping("/{id}/pay")
    @PreAuthorize(FINANCE)
    public PrepaymentView pay(@PathVariable Long id, @Valid @RequestBody PayReq req) {
        return prepayments.pay(id, req);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(READ)
    public PrepaymentView cancel(@PathVariable Long id, @Valid @RequestBody CancelReq req) {
        return prepayments.cancel(id, req);
    }

    @PostMapping("/{id}/refund")
    @PreAuthorize(FINANCE)
    public PrepaymentView refund(@PathVariable Long id, @Valid @RequestBody RefundReq req) {
        return prepayments.refund(id, req);
    }

    @GetMapping("/statements/{statementId}")
    @PreAuthorize(READ)
    public List<OffsetOption> forStatement(@PathVariable Long statementId) {
        return prepayments.forStatement(statementId);
    }

    @PostMapping("/statements/{statementId}")
    @PreAuthorize(FINANCE)
    public SettlementService.StatementView offset(@PathVariable Long statementId, @Valid @RequestBody OffsetReq req) {
        return prepayments.offset(statementId, req);
    }
}
