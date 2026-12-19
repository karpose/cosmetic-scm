package com.cosmetic.scm.oemqso;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/partners/{partnerId}/oem-qso")
@RequiredArgsConstructor
public class OemQsoController {
    private final OemQsoService service;

    @GetMapping
    public List<OemQso> list(@PathVariable Long partnerId) {
        return service.list(partnerId);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemQso register(@PathVariable Long partnerId, @Valid @RequestBody OemQsoService.RegisterReq req) {
        return service.register(partnerId, req);
    }

    @PostMapping("/{id}/void")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public OemQso invalidate(@PathVariable Long partnerId, @PathVariable Long id,
                             @Valid @RequestBody OemQsoService.VoidReq req) {
        return service.invalidate(partnerId, id, req);
    }
}
