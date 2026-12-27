package com.cosmetic.scm.purchase;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/purchase-rules")
@RequiredArgsConstructor
public class PurchaseRuleController {

    private static final String VIEW = "hasAnyRole('ADMIN','PURCHASE','FINANCE','QA','QSO')";

    private final PurchaseRuleService rules;

    @GetMapping
    @PreAuthorize(VIEW)
    public PurchaseRuleService.RulesView view() {
        return rules.view();
    }

    /** 改之前看看哪些单位会列入或移出合格名录。 */
    @GetMapping("/conditional-affected")
    @PreAuthorize(VIEW)
    public List<PurchaseRuleService.AffectedView> affected(@RequestParam boolean qualifies) {
        return rules.affected(qualifies);
    }

    @PostMapping("/conditional")
    @PreAuthorize("hasRole('QSO')")
    public List<PurchaseRuleService.AffectedView> setConditional(@Valid @RequestBody PurchaseRuleService.ConditionalReq req) {
        return rules.setConditional(req);
    }

    @PostMapping("/listed-source")
    @PreAuthorize("hasRole('QSO')")
    public PurchaseRuleService.RulesView setListedSource(@Valid @RequestBody PurchaseRuleService.ListedSourceReq req) {
        return rules.setListedSource(req);
    }

    @PostMapping("/raise-free")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public PurchaseRuleService.RulesView setRaiseFree(@Valid @RequestBody PurchaseRuleService.RaiseFreeReq req) {
        return rules.setRaiseFree(req);
    }

    @PostMapping("/po-approval")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public PurchaseRuleService.RulesView setPoApproval(@Valid @RequestBody PurchaseRuleService.PoApprovalReq req) {
        return rules.setPoApproval(req);
    }

    @PostMapping("/receipt-check")
    @PreAuthorize("hasRole('QSO')")
    public PurchaseRuleService.RulesView setReceiptCheck(@Valid @RequestBody PurchaseRuleService.ReceiptCheckReq req) {
        return rules.setReceiptCheck(req);
    }

    @PostMapping("/raw-sample")
    @PreAuthorize("hasRole('QSO')")
    public PurchaseRuleService.RulesView setRawSample(@Valid @RequestBody PurchaseRuleService.RawSampleReq req) {
        return rules.setRawSample(req);
    }

    @PostMapping("/shelf-from")
    @PreAuthorize("hasRole('QSO')")
    public PurchaseRuleService.RulesView setShelfFrom(@Valid @RequestBody PurchaseRuleService.ShelfFromReq req) {
        return rules.setShelfFrom(req);
    }

    @PostMapping("/contract")
    @PreAuthorize("hasRole('QSO')")
    public PurchaseRuleService.RulesView setContract(@Valid @RequestBody PurchaseRuleService.ContractReq req) {
        return rules.setContract(req);
    }

    @PostMapping("/oem-approval")
    @PreAuthorize("hasRole('ADMIN')")
    public PurchaseRuleService.RulesView setOemApproval(@Valid @RequestBody PurchaseRuleService.OemApprovalReq req) {
        return rules.setOemApproval(req);
    }

    @PostMapping("/over-receipt")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public PurchaseRuleService.RulesView setOverReceipt(@Valid @RequestBody PurchaseRuleService.OverReceiptReq req) {
        return rules.setOverReceipt(req);
    }

    @PostMapping("/supply-term")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public PurchaseRuleService.RulesView setSupplyTerm(@Valid @RequestBody PurchaseRuleService.SupplyTermReq req) {
        return rules.setSupplyTerm(req);
    }
}
