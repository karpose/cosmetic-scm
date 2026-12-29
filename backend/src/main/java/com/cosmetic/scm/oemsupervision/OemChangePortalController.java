package com.cosmetic.scm.oemsupervision;

import java.util.List;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 受托生产企业门户：主动申报生产条件/能力变化，查看历史申报及评估进展。 */
@RestController
@RequestMapping("/api/portal/oem/changes")
@RequiredArgsConstructor
public class OemChangePortalController {

    private final OemChangeService service;

    @GetMapping
    public List<OemChangeService.ChangeView> list() {
        return service.portalList();
    }

    @PostMapping
    public OemChangeService.ChangeView create(@Valid @RequestBody OemChangeService.PortalCreateReq req) {
        return service.portalCreate(req);
    }
}
