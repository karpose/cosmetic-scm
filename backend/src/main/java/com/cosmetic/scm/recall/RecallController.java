package com.cosmetic.scm.recall;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.recall.RecallService.CloseReq;
import com.cosmetic.scm.recall.RecallService.NotifyReq;
import com.cosmetic.scm.recall.RecallService.RecallReq;
import com.cosmetic.scm.recall.RecallService.RecallView;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 召回：发起和关闭只授予质量安全负责人；通知客户可由质量或销售人员登记。 */
@RestController
@RequestMapping("/api/recalls")
@RequiredArgsConstructor
public class RecallController {

    private final RecallService recalls;
    private final SignatureService signature;

    @GetMapping
    public List<RecallView> list() {
        return recalls.list();
    }

    @PostMapping
    @PreAuthorize("hasRole('QSO')")
    public RecallView create(@Valid @RequestBody RecallReq req) {
        return recalls.create(req, signature.verifyQso(req.password(), null));
    }

    @PostMapping("/notices/{noticeId}/notify")
    @PreAuthorize("hasAnyRole('QA','QSO','SALES')")
    public RecallView notify(@PathVariable Long noticeId, @Valid @RequestBody(required = false) NotifyReq req) {
        return recalls.notify(noticeId, req);
    }

    @PostMapping("/{id}/reports")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public RecallView addReport(@PathVariable Long id, @Valid @RequestBody RecallService.ReportReq req) {
        return recalls.addReport(id, req);
    }

    /** 受托厂没在门户确认停产的，登记线下通知。 */
    @PostMapping("/{id}/stop-orders/{moId}/notice")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public RecallView registerStopNotice(@PathVariable Long id, @PathVariable Long moId, @Valid @RequestBody RecallService.StopNoticeReq req) {
        return recalls.registerStopNotice(id, moId, req);
    }

    @PostMapping("/{id}/lift-stop")
    @PreAuthorize("hasRole('QSO')")
    public RecallView liftStop(@PathVariable Long id, @Valid @RequestBody RecallService.LiftReq req) {
        return recalls.liftStop(id, req, signature.verifyQso(req.password(), null));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasRole('QSO')")
    public RecallView close(@PathVariable Long id, @Valid @RequestBody CloseReq req) {
        return recalls.close(id, req, signature.verifyQso(req.password(), null));
    }
}
