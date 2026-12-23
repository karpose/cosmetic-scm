package com.cosmetic.scm.dashboard;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Display;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboard;
    private final CurrentUser currentUser;

    @GetMapping
    public Display summary() {
        return dashboard.displayFor(dashboard.summary(), currentUser.get().getRoles());
    }
}
