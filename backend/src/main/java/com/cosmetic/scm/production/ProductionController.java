package com.cosmetic.scm.production;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.production.ProductionService.CompleteReq;
import com.cosmetic.scm.production.ProductionService.CreateMoReq;
import com.cosmetic.scm.production.ProductionService.MoDetail;
import com.cosmetic.scm.production.ProductionService.MoView;
import com.cosmetic.scm.security.FormulaAccess;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/mfg-orders")
@RequiredArgsConstructor
public class ProductionController {

    private final ProductionService production;
    private final com.cosmetic.scm.common.ShortCache cache;
    private final OrderReadiness readiness;
    private final OrderExceptionService exceptions;
    private final MaterialReturnService returns;
    private final ProcessingFeeService fees;
    private final OrderApprovalService approvals;
    private final OrderChangeService orderChanges;
    private final FactoryReplyService replies;
    private final OrderPrintService prints;
    private final ReworkService reworks;
    private final FactoryPerformance performance;
    private final com.cosmetic.scm.security.SignatureService signature;

    @GetMapping
    public List<MoView> list() {
        return production.list();
    }

    /** 下单之前：这个成品在这家生产方还差什么。 */
    @GetMapping("/readiness")
    public OrderReadiness.View readiness(@org.springframework.web.bind.annotation.RequestParam Long factoryId,
                                         @org.springframework.web.bind.annotation.RequestParam Long fgItemId,
                                         @org.springframework.web.bind.annotation.RequestParam(defaultValue = "WHOLE") com.cosmetic.scm.domain.MoStage stage) {
        return readiness.preview(factoryId, fgItemId, stage);
    }

    /** 没完工的生产单各差什么。 */
    @GetMapping("/readiness/open")
    public List<OrderReadiness.View> openReadiness() {
        return readiness.open();
    }

    @GetMapping("/{id}/readiness")
    public OrderReadiness.View orderReadiness(@PathVariable Long id) {
        return readiness.forOrder(id);
    }

    @GetMapping("/{id}")
    public MoDetail detail(@PathVariable Long id) {
        return FormulaAccess.hidden() ? production.detail(id).withoutFormula() : production.detail(id);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public MoView create(@Valid @RequestBody CreateMoReq req) {
        MoView mo = production.create(req);
        // 在制量变了：补货建议不能再用缓存，否则建议量没变，用户可能重复生成
        cache.evictPrefix("planning:");
        return mo;
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public ProductionService.MoView cancel(@PathVariable Long id, @jakarta.validation.Valid @RequestBody ProductionService.CancelReq req) {
        ProductionService.MoView mo = production.cancel(id, req);
        cache.evictPrefix("planning:");
        return mo;
    }

    // ---------- 审批、变更、受托厂接单、打印 ----------

    @GetMapping("/approvals")
    public List<MoView> pendingApprovals() {
        return approvals.pending();
    }

    @PostMapping("/{id}/approval")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public MoView decideApproval(@PathVariable Long id, @Valid @RequestBody OrderApprovalService.DecideReq req) {
        MoView mo = approvals.decide(id, req);
        cache.evictPrefix("planning:");
        return mo;
    }

    // ---------- 返工单 ----------

    /** 下返工单之前：这批还能返工多少，不能返工的写明原因。 */
    @GetMapping("/reworks/basis")
    public ReworkService.Basis reworkBasis(@RequestParam Long batchId) {
        return reworks.basis(batchId);
    }

    @GetMapping("/reworks/pending")
    public List<MoView> pendingReworks() {
        return reworks.pending();
    }

    @PostMapping("/reworks")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','QA')")
    public MoView createRework(@Valid @RequestBody ReworkService.CreateReq req) {
        MoView mo = reworks.create(req);
        cache.evictPrefix("planning:");
        return mo;
    }

    /** 返工要经质量管理部门批准（GMP 第四十四条）。 */
    @PostMapping("/{id}/rework-approval")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public MoView decideRework(@PathVariable Long id, @Valid @RequestBody OrderApprovalService.DecideReq req) {
        MoView mo = reworks.decide(id, req);
        cache.evictPrefix("planning:");
        return mo;
    }

    @GetMapping("/changes")
    public List<OrderChangeService.ChangeView> pendingChanges() {
        return orderChanges.pending();
    }

    @GetMapping("/{id}/changes")
    public List<OrderChangeService.ChangeView> changeHistory(@PathVariable Long id) {
        return orderChanges.history(id);
    }

    @PostMapping("/{id}/changes")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public OrderChangeService.ChangeResult change(@PathVariable Long id, @Valid @RequestBody OrderChangeService.ChangeReq req) {
        OrderChangeService.ChangeResult r = orderChanges.change(id, req);
        cache.evictPrefix("planning:");
        return r;
    }

    @PostMapping("/changes/{changeId}/decide")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public MoView decideChange(@PathVariable Long changeId, @Valid @RequestBody OrderApprovalService.DecideReq req) {
        MoView mo = orderChanges.decide(changeId, req);
        cache.evictPrefix("planning:");
        return mo;
    }

    @GetMapping("/{id}/factory-replies")
    public List<FactoryReplyService.ReplyView> factoryReplies(@PathVariable Long id) {
        return replies.history(id);
    }

    @PostMapping("/{id}/factory-replies")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public List<FactoryReplyService.ReplyView> registerFactoryReply(@PathVariable Long id, @Valid @RequestBody FactoryReplyService.OfflineReq req) {
        return replies.registerOffline(id, req);
    }

    @PostMapping("/{id}/factory-promise")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public void registerFactoryPromise(@PathVariable Long id, @Valid @RequestBody FactoryReplyService.PromiseReq req) {
        replies.registerPromise(id, req);
    }

    /** 受托厂绩效。只有数量、比例和评分，没有金额，也看不出配方用量。 */
    @GetMapping("/factory-performance")
    public List<FactoryPerformance.Row> factoryPerformance(@RequestParam(required = false) java.time.LocalDate from, @RequestParam(required = false) java.time.LocalDate to) {
        return performance.report(from, to);
    }

    @PostMapping("/{id}/factory-replies/answer")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public List<FactoryReplyService.ReplyView> answerFactory(@PathVariable Long id, @Valid @RequestBody FactoryReplyService.AnswerReq req) {
        return replies.answer(id, req);
    }

    @GetMapping("/{id}/print")
    public OrderPrintService.PrintView print(@PathVariable Long id) {
        return prints.print(id);
    }

    /** 加量以后按新的计划数量补发品牌供料。 */
    @PostMapping("/{id}/top-up")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE')")
    public MoDetail topUp(@PathVariable Long id) {
        return production.topUp(id);
    }

    /** 分批完工后不再生产剩下的数量。 */
    @PostMapping("/{id}/finish")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION')")
    public MoDetail finish(@PathVariable Long id, @Valid @RequestBody ProductionService.FinishReq req) {
        MoDetail d = production.finish(id, req);
        cache.evictPrefix("planning:");
        return d;
    }

    @PostMapping("/{id}/issue")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE')")
    public MoView issue(@PathVariable Long id) {
        return production.issue(id);
    }

    @PostMapping("/{id}/supplement")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE')")
    public MoDetail supplement(@PathVariable Long id, @Valid @RequestBody ProductionService.SupplementReq req) {
        return production.supplement(id, req);
    }

    @PostMapping("/{id}/return-material")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE')")
    public MoDetail returnMaterial(@PathVariable Long id, @Valid @RequestBody ProductionService.ReturnMaterialReq req) {
        return production.returnMaterial(id, req);
    }

    /** 自产余料退库等质量部门确认的。数量能推出配方用量。 */
    @GetMapping("/material-returns")
    public List<MaterialReturnService.ReturnView> pendingReturns() {
        FormulaAccess.require();
        return returns.pending();
    }

    @PostMapping("/{id}/material-returns/{returnId}/decision")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public MoDetail decideReturn(@PathVariable Long id, @PathVariable Long returnId, @Valid @RequestBody MaterialReturnService.DecideReq req) {
        returns.decide(id, returnId, req, signature.verify(req.password()));
        return detail(id);
    }

    @GetMapping("/oem-consignment")
    public List<ProductionService.OemConsignmentRow> oemConsignment() {
        FormulaAccess.require();
        return production.oemConsignment();
    }

    @GetMapping("/material-variance")
    public ProductionService.MaterialVarianceView materialVariance() {
        FormulaAccess.require();
        return production.materialVarianceView();
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','WAREHOUSE')")
    public MoView complete(@PathVariable Long id, @Valid @RequestBody CompleteReq req) {
        return production.complete(id, req);
    }

    @PostMapping("/{id}/processing-fee")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public ProcessingFeeService.SetFeeResult setProcessingFee(@PathVariable Long id, @Valid @RequestBody ProcessingFeeService.SetFeeReq req) {
        return fees.setFee(id, req);
    }

    /** 等签批的加工费改价申请，含金额，只给有采购价格权限的岗位。 */
    @GetMapping("/fee-changes")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public List<ProcessingFeeService.FeeChangeView> feeChanges() {
        return fees.pending();
    }

    @PostMapping("/fee-changes/{changeId}/decide")
    @PreAuthorize("hasAnyRole('ADMIN','PURCHASE','FINANCE')")
    public MoView decideFeeChange(@PathVariable Long changeId, @Valid @RequestBody ProcessingFeeService.DecideReq req) {
        return fees.decide(changeId, req);
    }

    /** 寄存仓里的料报废、丢失，记到这张单上。 */
    @PostMapping("/{id}/material-loss")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public MoDetail materialLoss(@PathVariable Long id, @Valid @RequestBody OrderExceptionService.LossReq req) {
        exceptions.registerLoss(id, req, signature.verify(req.password()));
        return detail(id);
    }

    /** 整批没有做成，没有成品入库。 */
    @PostMapping("/{id}/scrap")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public MoDetail scrap(@PathVariable Long id, @Valid @RequestBody OrderExceptionService.ScrapOrderReq req) {
        exceptions.scrapOrder(id, req, signature.verify(req.password()));
        cache.evictPrefix("planning:");
        return detail(id);
    }
}
