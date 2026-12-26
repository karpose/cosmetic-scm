package com.cosmetic.scm.production;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.ShortCache;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/own-production")
@RequiredArgsConstructor
public class OwnProductionController {

    private final OwnProductionService own;
    private final SignatureService signature;
    private final ShortCache cache;

    @GetMapping
    public OwnProductionService.View view() {
        return own.view();
    }

    @PutMapping
    @PreAuthorize("hasRole('ADMIN')")
    public OwnProductionService.View change(@Valid @RequestBody OwnProductionService.ChangeReq req) {
        OwnProductionService.View v = own.change(req, signature.verify(req.password()));
        // 补货建议的默认生产方会变
        cache.evictPrefix("planning:");
        return v;
    }
}
