package com.cosmetic.scm.production;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 代工厂门户：签收品牌供料、看本厂寄存仓料账、提交盘点。服务按所属单位过滤。 */
@RestController
@RequestMapping("/api/portal/oem/materials")
@RequiredArgsConstructor
public class OemMaterialPortalController {

    private final OemMaterialService materials;
    private final OemReceiptService receipts;
    private final OemCountService counts;

    @GetMapping
    public OemMaterialService.PortalView mine() {
        return materials.mine();
    }

    @PostMapping("/receipts/{moId}")
    public OemMaterialService.PortalView sign(@PathVariable Long moId, @Valid @RequestBody OemReceiptService.SignReq req) {
        receipts.signInPortal(moId, req);
        return materials.mine();
    }

    @PostMapping("/counts")
    public OemMaterialService.PortalView count(@Valid @RequestBody OemCountService.CountReq req) {
        counts.submitInPortal(req);
        return materials.mine();
    }
}
