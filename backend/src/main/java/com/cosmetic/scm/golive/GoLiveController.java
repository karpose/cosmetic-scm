package com.cosmetic.scm.golive;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/golive")
@RequiredArgsConstructor
public class GoLiveController {

    private final GoLiveService golive;
    private final ControlSettings controls;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','QA','QSO')")
    public GoLiveService.Checklist checklist() {
        return golive.checklist();
    }

    /** 管控参数的生效值，只读。改参数要改部署配置并重启，每次变化在启动时写审计（ControlSettingsAudit）。 */
    @GetMapping("/controls")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','QA','QSO')")
    public java.util.List<ControlSettings.ControlView> controls() {
        return controls.current();
    }
}
