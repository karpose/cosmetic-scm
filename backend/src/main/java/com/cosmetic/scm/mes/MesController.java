package com.cosmetic.scm.mes;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.mes.MesService.ClearanceReq;
import com.cosmetic.scm.mes.MesService.CorrectionDecideReq;
import com.cosmetic.scm.mes.MesService.CorrectionReq;
import com.cosmetic.scm.mes.MesService.RecordView;
import com.cosmetic.scm.mes.MesService.ReviewReq;
import com.cosmetic.scm.mes.MesService.StepReq;
import com.cosmetic.scm.mes.MesService.WeighingReq;
import com.cosmetic.scm.mes.MesService.WorkbenchView;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 工艺路线、生产区域、车间执行工作台与电子批生产记录接口。 */
@RestController
@RequestMapping("/api/mes")
@RequiredArgsConstructor
public class MesController {

    private final MesService mes;
    private final RoutingService routings;
    private final WorkAreaService areas;
    private final SignatureService signature;

    @GetMapping("/workbench")
    public WorkbenchView workbench() {
        return mes.workbench();
    }

    @GetMapping("/routings/{fgItemId}")
    public List<RoutingService.StepView> routing(@PathVariable Long fgItemId) {
        return routings.current(fgItemId);
    }

    @GetMapping("/routings/{fgItemId}/versions")
    public List<RoutingService.VersionView> routingVersions(@PathVariable Long fgItemId) {
        return routings.versions(fgItemId);
    }

    @PostMapping("/routings/{fgItemId}/versions")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','PRODUCTION')")
    public List<RoutingService.VersionView> submitRouting(@PathVariable Long fgItemId, @Valid @RequestBody RoutingService.SubmitReq req) {
        return routings.submit(fgItemId, req);
    }

    @PostMapping("/routings/{fgItemId}/versions/{versionId}/decision")
    @PreAuthorize("hasRole('QSO')")
    public List<RoutingService.VersionView> decideRouting(@PathVariable Long fgItemId, @PathVariable Long versionId, @Valid @RequestBody RoutingService.DecideReq req) {
        return routings.decide(fgItemId, versionId, req, signature.verify(req.password()));
    }

    @PostMapping("/routings/{fgItemId}/versions/{versionId}/withdraw")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','PRODUCTION')")
    public List<RoutingService.VersionView> withdrawRouting(@PathVariable Long fgItemId, @PathVariable Long versionId) {
        return routings.withdraw(fgItemId, versionId);
    }

    @GetMapping("/areas")
    public List<WorkAreaService.AreaView> areas() {
        return areas.list();
    }

    @PostMapping("/areas")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','QA','QSO')")
    public WorkAreaService.AreaView createArea(@Valid @RequestBody WorkAreaService.AreaReq req) {
        return areas.create(req);
    }

    @PutMapping("/areas/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','QA','QSO')")
    public WorkAreaService.AreaView updateArea(@PathVariable Long id, @Valid @RequestBody WorkAreaService.BindEnvReq req) {
        return areas.update(id, req);
    }

    @PostMapping("/areas/{id}/active")
    @PreAuthorize("hasAnyRole('ADMIN','PRODUCTION','QA','QSO')")
    public WorkAreaService.AreaView setAreaActive(@PathVariable Long id, @RequestParam boolean value) {
        return areas.setActive(id, value);
    }

    @GetMapping("/records/{moId}")
    public RecordView record(@PathVariable Long moId) {
        return mes.record(moId);
    }

    @PostMapping("/records/{moId}/clearance")
    @PreAuthorize("hasAnyRole('PRODUCTION','QA','QSO')")
    public RecordView clearance(@PathVariable Long moId, @Valid @RequestBody ClearanceReq req) {
        return mes.clearance(moId, req, signature.verify(req.password()));
    }

    /** 开工前清场作废重做（尚未执行任何工序时）。 */
    @PostMapping("/records/{moId}/before-clearance/void")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public RecordView voidBeforeClearance(@PathVariable Long moId, @Valid @RequestBody MesService.VoidReq req) {
        return mes.voidBeforeClearance(moId, req, signature.verify(req.password()));
    }

    /** 清场以后还要补料、退料的，作废后重做。 */
    @PostMapping("/records/{moId}/final-clearance/void")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public RecordView voidFinalClearance(@PathVariable Long moId, @Valid @RequestBody MesService.VoidReq req) {
        return mes.voidFinalClearance(moId, req, signature.verify(req.password()));
    }

    @PostMapping("/records/{moId}/steps/{stepNo}/start")
    @PreAuthorize("hasRole('PRODUCTION')")
    public RecordView startStep(@PathVariable Long moId, @PathVariable int stepNo) {
        return mes.startStep(moId, stepNo);
    }

    @PostMapping("/records/{moId}/steps/{stepNo}")
    @PreAuthorize("hasRole('PRODUCTION')")
    public RecordView step(@PathVariable Long moId, @PathVariable int stepNo, @Valid @RequestBody StepReq req) {
        return mes.recordStep(moId, stepNo, req);
    }

    @PostMapping("/records/{moId}/steps/{stepNo}/review")
    @PreAuthorize("hasAnyRole('PRODUCTION','QA','QSO')")
    public RecordView review(@PathVariable Long moId, @PathVariable int stepNo, @Valid @RequestBody ReviewReq req) {
        return mes.review(moId, stepNo, signature.verify(req.password()));
    }

    @PostMapping("/records/{moId}/steps/{stepNo}/corrections")
    @PreAuthorize("hasAnyRole('PRODUCTION','QA','QSO')")
    public RecordView requestCorrection(@PathVariable Long moId, @PathVariable int stepNo, @Valid @RequestBody CorrectionReq req) {
        return mes.requestCorrection(moId, stepNo, req);
    }

    @PostMapping("/records/{moId}/corrections/{correctionId}/decision")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public RecordView decideCorrection(@PathVariable Long moId, @PathVariable Long correctionId, @Valid @RequestBody CorrectionDecideReq req) {
        return mes.decideCorrection(moId, correctionId, req, signature.verify(req.password()));
    }

    @PostMapping("/records/{moId}/weighings")
    @PreAuthorize("hasRole('PRODUCTION')")
    public RecordView addWeighing(@PathVariable Long moId, @Valid @RequestBody WeighingReq req) {
        return mes.addWeighing(moId, req);
    }

    @PostMapping("/records/{moId}/weighings/{checkId}/verify")
    @PreAuthorize("hasAnyRole('PRODUCTION','QA','QSO')")
    public RecordView verifyWeighing(@PathVariable Long moId, @PathVariable Long checkId, @Valid @RequestBody ReviewReq req) {
        return mes.verifyWeighing(moId, checkId, signature.verify(req.password()));
    }
}
