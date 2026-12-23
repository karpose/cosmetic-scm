package com.cosmetic.scm.oemsupply;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** 代工厂门户：查看发到本厂的品牌供料批次的验收结果并确认收到。服务按所属单位过滤。 */
@RestController
@RequestMapping("/api/portal/oem/material-results")
@RequiredArgsConstructor
public class OemResultPortalController {

    private final OemResultService service;

    @GetMapping
    public List<OemResultService.Row> mine() {
        return service.mine();
    }

    @PostMapping("/ack")
    public List<OemResultService.Row> ack(@Valid @RequestBody OemResultService.PortalReq req) {
        return service.ack(req);
    }
}
