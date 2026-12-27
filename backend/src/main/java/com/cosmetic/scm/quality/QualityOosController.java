package com.cosmetic.scm.quality;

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

/** OOS 实验室超标调查与成品 COA 出厂检验报告接口（V109）。 */
@RestController
@RequestMapping("/api/quality")
@RequiredArgsConstructor
public class QualityOosController {

    private static final String QUALITY = "hasAnyRole('QA','QSO')";

    private final OosCoaService oosCoa;

    @GetMapping("/oos")
    public List<OosCoaService.OosView> listOos() {
        return oosCoa.listOos();
    }

    @PostMapping("/oos")
    @PreAuthorize(QUALITY)
    public OosCoaService.OosView openOos(@Valid @RequestBody OosCoaService.OpenOosReq req) {
        return oosCoa.openOos(req);
    }

    @PostMapping("/oos/{id}/phase1")
    @PreAuthorize(QUALITY)
    public OosCoaService.OosView phase1(@PathVariable Long id, @Valid @RequestBody OosCoaService.Phase1Req req) {
        return oosCoa.submitPhase1(id, req);
    }

    @PostMapping("/oos/{id}/approve-retest")
    @PreAuthorize(QUALITY)
    public OosCoaService.OosView approveRetest(@PathVariable Long id, @Valid @RequestBody OosCoaService.ApproveRetestReq req) {
        return oosCoa.approveRetest(id, req);
    }

    @PostMapping("/oos/{id}/phase2")
    @PreAuthorize(QUALITY)
    public OosCoaService.OosView phase2(@PathVariable Long id, @Valid @RequestBody OosCoaService.Phase2Req req) {
        return oosCoa.submitPhase2(id, req);
    }

    @PostMapping("/oos/{id}/close")
    @PreAuthorize("hasRole('QSO')")
    public OosCoaService.OosView closeOos(@PathVariable Long id, @Valid @RequestBody OosCoaService.CloseOosReq req) {
        return oosCoa.closeOos(id, req);
    }

    @GetMapping("/batches/{id}/coa")
    public OosCoaService.CoaReport coa(@PathVariable Long id) {
        return oosCoa.coa(id);
    }
}
