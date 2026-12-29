package com.cosmetic.scm.oemsupervision;

import java.util.List;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 受托生产企业门户：查看本厂监督记录与发现项（脱敏视图），提交整改回复。 */
@RestController
@RequestMapping("/api/portal/oem/supervisions")
@RequiredArgsConstructor
public class OemSupervisionPortalController {

    private final OemSupervisionService service;

    @GetMapping
    public List<OemSupervisionService.PortalRecordView> list() {
        return service.portalList();
    }

    @PostMapping("/{id}/findings/{findingId}/reply")
    public OemSupervisionService.PortalRecordView reply(@PathVariable Long id, @PathVariable Long findingId,
                                                        @Valid @RequestBody OemSupervisionService.PortalReplyReq req) {
        return service.portalReplyFinding(id, findingId, req);
    }
}
