package com.cosmetic.scm.production;

import java.util.List;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 品牌方委外执行协同接口：首件审核、ASN 发运签收、受托厂余料退回/销毁申请审批、受托厂绩效快照发布。 */
@RestController
@RequestMapping("/api/oem-execution")
@RequiredArgsConstructor
public class OemExecutionController {

    private final OemExecutionService service;

    @GetMapping("/first-articles")
    public List<OemExecutionService.FirstArticleView> listFirstArticles() {
        return service.listFirstArticles();
    }

    @PostMapping("/first-articles/{id}/review")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO')")
    public OemExecutionService.FirstArticleView reviewFirstArticle(@PathVariable Long id,
                                                                   @Valid @RequestBody OemExecutionService.ReviewReq req) {
        return service.reviewFirstArticle(id, req);
    }

    @GetMapping("/shipments")
    public List<OemExecutionService.ShipmentView> listShipments() {
        return service.listShipments();
    }

    @PostMapping("/shipments/{id}/receive")
    @PreAuthorize("hasAnyRole('ADMIN','WAREHOUSE','PRODUCTION','QA')")
    public OemExecutionService.ShipmentView receiveShipment(@PathVariable Long id,
                                                            @Valid @RequestBody(required = false) OemExecutionService.ReceiveReq req) {
        return service.receiveShipment(id, req);
    }

    @GetMapping("/disposal-requests")
    public List<OemExecutionService.DisposalRequestView> listDisposalRequests() {
        return service.listDisposalRequests();
    }

    @PostMapping("/disposal-requests/{id}/review")
    @PreAuthorize("hasAnyRole('ADMIN','WAREHOUSE','PRODUCTION','QA','QSO')")
    public OemExecutionService.DisposalRequestView reviewDisposalRequest(@PathVariable Long id,
                                                                         @Valid @RequestBody OemExecutionService.ReviewReq req) {
        return service.reviewDisposalRequest(id, req);
    }

    @GetMapping("/perf-snapshots")
    public List<OemExecutionService.PerfSnapshotView> listPerfSnapshots() {
        return service.listPerfSnapshots();
    }

    @PostMapping("/perf-snapshots")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','PRODUCTION')")
    public OemExecutionService.PerfSnapshotView createPerfSnapshot(@Valid @RequestBody OemExecutionService.PerfSnapshotReq req) {
        return service.createPerfSnapshot(req);
    }

    @PostMapping("/perf-snapshots/{id}/publish")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','PRODUCTION')")
    public OemExecutionService.PerfSnapshotView publishPerfSnapshot(@PathVariable Long id,
                                                                    @Valid @RequestBody(required = false) OemExecutionService.PublishReq req) {
        return service.publishPerfSnapshot(id, req);
    }
}
