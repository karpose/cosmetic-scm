package com.cosmetic.scm.oemsupply;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 受托生产企业门户技术资料：成品出厂检验标准、已批准标签设计稿查阅与版本签收确认。 */
@RestController
@RequestMapping("/api/portal/oem/tech")
@RequiredArgsConstructor
public class OemTechPortalController {

    private final OemTechPortalService service;

    @GetMapping
    public OemTechPortalService.TechOverview overview() {
        return service.overview();
    }

    @PostMapping("/artworks/{artworkId}/ack")
    public OemTechPortalService.ArtworkView ackArtwork(@PathVariable Long artworkId,
                                                       @Valid @RequestBody(required = false) OemTechPortalService.AckReq req) {
        return service.ackArtwork(artworkId, req);
    }
}
