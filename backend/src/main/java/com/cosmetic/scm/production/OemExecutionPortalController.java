package com.cosmetic.scm.production;

import java.util.List;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 受托生产企业门户执行协同接口：首件提交、ASN 发货单、余料退回/销毁申请、绩效改进通报确认。 */
@RestController
@RequestMapping("/api/portal/oem/execution")
@RequiredArgsConstructor
public class OemExecutionPortalController {

    private final OemExecutionService service;

    @GetMapping("/first-articles")
    public List<OemExecutionService.FirstArticleView> listFirstArticles() {
        return service.portalFirstArticles();
    }

    @PostMapping("/first-articles")
    public OemExecutionService.FirstArticleView submitFirstArticle(@Valid @RequestBody OemExecutionService.FirstArticleReq req) {
        return service.portalSubmitFirstArticle(req);
    }

    @GetMapping("/shipments")
    public List<OemExecutionService.ShipmentView> listShipments() {
        return service.portalShipments();
    }

    @PostMapping("/shipments")
    public OemExecutionService.ShipmentView submitShipment(@Valid @RequestBody OemExecutionService.ShipmentReq req) {
        return service.portalSubmitShipment(req);
    }

    @GetMapping("/consign-batches")
    public List<OemExecutionService.ConsignBatchView> listConsignBatches() {
        return service.portalConsignBatches();
    }

    @GetMapping("/disposal-requests")
    public List<OemExecutionService.DisposalRequestView> listDisposalRequests() {
        return service.portalDisposalRequests();
    }

    @PostMapping("/disposal-requests")
    public OemExecutionService.DisposalRequestView submitDisposalRequest(@Valid @RequestBody OemExecutionService.DisposalRequestReq req) {
        return service.portalSubmitDisposalRequest(req);
    }

    @GetMapping("/perf-notices")
    public List<OemExecutionService.PerfSnapshotView> listPerfNotices() {
        return service.portalPerfNotices();
    }

    @PostMapping("/perf-notices/{id}/ack")
    public OemExecutionService.PerfSnapshotView ackPerfNotice(@PathVariable Long id,
                                                              @Valid @RequestBody OemExecutionService.AckNoteReq req) {
        return service.portalAckPerfNotice(id, req);
    }
}
