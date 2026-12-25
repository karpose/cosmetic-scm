package com.cosmetic.scm.purchase;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.purchase.PurchaseService.CreatePoReq;
import com.cosmetic.scm.purchase.PurchaseService.PoView;
import com.cosmetic.scm.purchase.PurchaseService.ReceiveReq;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/purchase-orders")
@RequiredArgsConstructor
public class PurchaseController {

    private final PurchaseService purchase;
    private final PoPriceService prices;
    private final PoApprovalService approvals;
    private final PoChangeService changes;
    private final PoPrintService prints;
    private final ReceiptDisputeService receiptDisputes;

    @GetMapping("/summary")
    public PurchaseService.PoSummary summary() {
        return purchase.summary();
    }

    @GetMapping("/expedite")
    public List<PurchaseService.ExpediteRow> expedite() {
        return purchase.expediteBoard();
    }

    @GetMapping
    public List<PoView> list() {
        return purchase.list();
    }

    @GetMapping("/{id}")
    public PoView get(@PathVariable Long id) {
        return purchase.get(id);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE')")
    public PoView create(@Valid @RequestBody CreatePoReq req) {
        return purchase.create(req);
    }

    @PostMapping("/{id}/prices")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE')")
    public PoPriceService.SetPriceResult setPrices(@PathVariable Long id, @Valid @RequestBody PurchaseService.SetPriceReq req) {
        return prices.setPrices(id, req);
    }

    /** 等签批的改价申请，带金额，只给有采购价格权限的岗位。 */
    @GetMapping("/price-changes")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public List<PoPriceService.ChangeView> priceChanges() {
        return prices.pending();
    }

    @PostMapping("/price-changes/{changeId}/decide")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public PoView decidePriceChange(@PathVariable Long changeId, @Valid @RequestBody PoPriceService.DecideReq req) {
        return prices.decide(changeId, req);
    }

    /** 等审批的采购单，带金额，只给有采购价格权限的岗位。 */
    @GetMapping("/pending-approvals")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public List<PoApprovalService.PendingView> pendingApprovals() {
        return approvals.pending();
    }

    @PostMapping("/{id}/approval")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public PoView decideApproval(@PathVariable Long id, @Valid @RequestBody PoPriceService.DecideReq req) {
        return approvals.decide(id, req);
    }

    /** 等审批的变更，带金额。 */
    @GetMapping("/pending-changes")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public List<PoChangeService.PendingView> pendingChanges() {
        return changes.pending();
    }

    @GetMapping("/{id}/changes")
    public List<PoChangeService.ChangeView> changes(@PathVariable Long id) {
        return changes.history(id);
    }

    @PostMapping("/{id}/changes")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE')")
    public PoChangeService.ChangeResult change(@PathVariable Long id, @Valid @RequestBody PoChangeService.ChangeReq req) {
        return changes.change(id, req);
    }

    @PostMapping("/changes/{changeId}/decide")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public PoView decideChange(@PathVariable Long changeId, @Valid @RequestBody PoPriceService.DecideReq req) {
        return changes.decide(changeId, req);
    }

    /** 打印稿带单价，只给有采购价格权限的岗位。 */
    @GetMapping("/{id}/print")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public PoPrintService.PrintView print(@PathVariable Long id) {
        return prints.print(id);
    }

    /** 收货前要看到的提醒：供应商已移出名录、资质过期，物料已禁用。 */
    @GetMapping("/{id}/receipt-warnings")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','WAREHOUSE')")
    public List<String> receiptWarnings(@PathVariable Long id) {
        return purchase.receiptWarnings(id);
    }

    /** 每一行这次最多能收多少，含允许超收的部分。 */
    @GetMapping("/{id}/receipt-limits")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','WAREHOUSE')")
    public List<PurchaseService.ReceiptLimit> receiptLimits(@PathVariable Long id) {
        return purchase.receiptLimits(id);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE')")
    public PurchaseService.PoView close(@PathVariable Long id, @jakarta.validation.Valid @RequestBody PurchaseService.CloseReq req) {
        return purchase.close(id, req);
    }

    @PostMapping("/{id}/receipts")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','WAREHOUSE')")
    public Map<String, List<String>> receive(@PathVariable Long id, @Valid @RequestBody ReceiveReq req) {
        return Map.of("batchNos", purchase.receive(id, req));
    }

    @GetMapping("/shipments/{id}/receipt-dispute")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE')")
    public ReceiptDisputeService.Details receiptDispute(@PathVariable Long id) {
        return receiptDisputes.get(id);
    }

    @PostMapping("/shipments/{id}/receipt-dispute/resolve")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE')")
    public ReceiptDisputeService.DisputeView resolveReceiptDispute(@PathVariable Long id,
            @Valid @RequestBody ReceiptDisputeService.ResolveReq req) {
        return receiptDisputes.resolve(id, req);
    }
}
