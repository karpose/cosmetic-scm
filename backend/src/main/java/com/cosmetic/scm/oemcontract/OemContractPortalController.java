package com.cosmetic.scm.oemcontract;

import java.util.List;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 受托生产企业门户：查看本厂的委托生产合同摘要、有效期、供料分工、损耗率上限及覆盖成品。 */
@RestController
@RequestMapping("/api/portal/oem/contracts")
@RequiredArgsConstructor
public class OemContractPortalController {

    private final OemContractService service;

    @GetMapping
    public List<OemContractService.PortalContractView> list() {
        return service.portalList();
    }
}
