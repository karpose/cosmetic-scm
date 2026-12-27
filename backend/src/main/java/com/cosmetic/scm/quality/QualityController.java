package com.cosmetic.scm.quality;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.inventory.InventoryService.BatchView;
import com.cosmetic.scm.quality.QualityService.FreezeReq;
import com.cosmetic.scm.quality.QualityService.MaterialDecisionReq;
import com.cosmetic.scm.quality.QualityService.QueueView;
import com.cosmetic.scm.quality.QualityService.ReleaseReq;
import com.cosmetic.scm.quality.QualityService.UnfreezeReq;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 质量签批接口。上市放行只授予质量安全负责人（QSO）角色，管理员也不能代签。
 */
@RestController
@RequestMapping("/api/quality")
@RequiredArgsConstructor
public class QualityController {

    private final QualityService quality;
    private final SignatureService signature;

    @GetMapping("/queue")
    public QueueView queue() {
        return quality.queue();
    }

    @GetMapping("/summary")
    public QualityService.QualitySummary summary() {
        return quality.summary();
    }

    @GetMapping("/ncr-dispositions")
    public List<QualityService.NcrDispositionRow> ncrDispositions() {
        return quality.ncrDispositions();
    }

    /** 标签标注的生产企业和实际生产方的核对结果，期初导入的批次返回 204。 */
    @GetMapping("/batches/{id}/label-check")
    public org.springframework.http.ResponseEntity<com.cosmetic.scm.plm.LabelChecks.Check> labelCheck(@PathVariable Long id) {
        return quality.labelCheck(id).map(org.springframework.http.ResponseEntity::ok).orElse(org.springframework.http.ResponseEntity.noContent().build());
    }

    /** 自产批次的批生产记录情况；委托生产和期初的返回空。 */
    @GetMapping("/batches/{id}/batch-record")
    public QualityService.BatchRecordCheck batchRecord(@PathVariable Long id) {
        return quality.batchRecord(id).orElse(null);
    }

    /** 生产方现在不在合格名录、许可证过期或已停止委托的，放行弹窗提醒。 */
    @GetMapping("/batches/{id}/factory-problems")
    public List<String> factoryProblems(@PathVariable Long id) {
        return quality.factoryProblems(id);
    }

    /** 放行弹窗里可以选作出厂检验报告的文件。 */
    @GetMapping("/batches/{id}/report-files")
    public QualityService.ReportFiles reportFiles(@PathVariable Long id) {
        return quality.reportFiles(id);
    }

    @PostMapping("/batches/{id}/material-decision")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public BatchView materialDecision(@PathVariable Long id, @Valid @RequestBody MaterialDecisionReq req) {
        return quality.materialDecision(id, req, signature.verify(req.password()));
    }

    @PostMapping("/batches/{id}/market-release")
    @PreAuthorize("hasRole('QSO')")
    public BatchView marketRelease(@PathVariable Long id, @Valid @RequestBody ReleaseReq req) {
        return quality.marketRelease(id, req, signature.verifyQso(req.password(), com.cosmetic.scm.domain.QsoDuty.RELEASE));
    }

    @PostMapping("/freeze")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public Map<String, List<String>> freeze(@Valid @RequestBody FreezeReq req) {
        return Map.of("frozen", quality.freeze(req, signature.verify(req.password())));
    }

    @PostMapping("/batches/{id}/unfreeze")
    @PreAuthorize("hasRole('QSO')")
    public BatchView unfreeze(@PathVariable Long id, @Valid @RequestBody UnfreezeReq req) {
        return quality.unfreeze(id, req, signature.verifyQso(req.password(), com.cosmetic.scm.domain.QsoDuty.RELEASE));
    }
}
