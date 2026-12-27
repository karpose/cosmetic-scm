package com.cosmetic.scm.purchase;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.purchase.PurchaseRequestService.DecideReq;
import com.cosmetic.scm.purchase.PurchaseRequestService.LinkOption;
import com.cosmetic.scm.purchase.PurchaseRequestService.LinkReq;
import com.cosmetic.scm.purchase.PurchaseRequestService.OrderReq;
import com.cosmetic.scm.purchase.PurchaseRequestService.ReasonReq;
import com.cosmetic.scm.purchase.PurchaseRequestService.RequestView;
import com.cosmetic.scm.purchase.PurchaseRequestService.SaveReq;
import com.cosmetic.scm.security.FormulaAccess;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 采购申请。按生产单备的料能推出配方用量，销售和只读账号看不到。 */
@RestController
@RequestMapping("/api/purchase-requests")
@RequiredArgsConstructor
public class PurchaseRequestController {

    private static final String APPLY = "hasAnyRole('ADMIN','PURCHASE','PRODUCTION','WAREHOUSE','QA','QSO')";
    private static final String BUY = "hasAnyRole('ADMIN','PURCHASE')";

    private final PurchaseRequestService requests;

    @GetMapping
    public List<RequestView> list() {
        FormulaAccess.require();
        return requests.list();
    }

    @PostMapping
    @PreAuthorize(APPLY)
    public RequestView create(@Valid @RequestBody SaveReq req) {
        return requests.create(req);
    }

    @PutMapping("/{id}")
    @PreAuthorize(APPLY)
    public RequestView update(@PathVariable Long id, @Valid @RequestBody SaveReq req) {
        return requests.update(id, req);
    }

    @PostMapping("/{id}/withdraw")
    @PreAuthorize(APPLY)
    public RequestView withdraw(@PathVariable Long id, @Valid @RequestBody ReasonReq req) {
        return requests.withdraw(id, req);
    }

    @PostMapping("/{id}/decide")
    @PreAuthorize(BUY)
    public RequestView decide(@PathVariable Long id, @Valid @RequestBody DecideReq req) {
        return requests.decide(id, req);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(BUY)
    public RequestView close(@PathVariable Long id, @Valid @RequestBody ReasonReq req) {
        return requests.close(id, req);
    }

    /** 转成采购单，可以合并几张申请，按供应商分单。 */
    @PostMapping("/order")
    @PreAuthorize(BUY)
    public List<PurchaseService.PoView> order(@Valid @RequestBody OrderReq req) {
        return requests.order(req);
    }

    @GetMapping("/{id}/link-options")
    @PreAuthorize(BUY)
    public List<LinkOption> linkOptions(@PathVariable Long id) {
        return requests.linkOptions(id);
    }

    @PostMapping("/{id}/links")
    @PreAuthorize(BUY)
    public RequestView link(@PathVariable Long id, @Valid @RequestBody LinkReq req) {
        return requests.linkOrder(id, req);
    }
}
