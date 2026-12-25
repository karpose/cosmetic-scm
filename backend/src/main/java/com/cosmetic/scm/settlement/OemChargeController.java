package com.cosmetic.scm.settlement;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.settlement.OemChargeService.Basis;
import com.cosmetic.scm.settlement.OemChargeService.CancelReq;
import com.cosmetic.scm.settlement.OemChargeService.ChargeView;
import com.cosmetic.scm.settlement.OemChargeService.CreateReq;
import com.cosmetic.scm.settlement.OemChargeService.OfflineReq;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 向受托厂扣款。金额只给采购和财务看。 */
@RestController
@RequestMapping("/api/oem-charges")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
public class OemChargeController {

    private final OemChargeService charges;

    @GetMapping
    public List<ChargeView> list() {
        return charges.list();
    }

    @GetMapping("/basis")
    public Basis basis(@RequestParam Long moId) {
        return charges.basis(moId);
    }

    @PostMapping
    public ChargeView create(@Valid @RequestBody CreateReq req) {
        return charges.create(req);
    }

    @PostMapping("/{id}/offline-confirm")
    public ChargeView offlineConfirm(@PathVariable Long id, @Valid @RequestBody OfflineReq req) {
        return charges.offlineConfirm(id, req);
    }

    @PostMapping("/{id}/cancel")
    public ChargeView cancel(@PathVariable Long id, @Valid @RequestBody CancelReq req) {
        return charges.cancel(id, req);
    }
}
