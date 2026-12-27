package com.cosmetic.scm.plm;

import java.util.List;

import com.cosmetic.scm.master.MasterDtos.BomLineReq;
import com.cosmetic.scm.plm.ProductStandardService.StandardView;
import com.cosmetic.scm.security.FormulaAccess;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 产品和规格、产品执行的标准。标准里有全成分和工艺，内容不给销售和只读账号看；一览只有版本和状态，都能看。 */
@RestController
@RequestMapping("/api/plm")
@RequiredArgsConstructor
public class ProductController {

    private static final String QSO = "hasRole('QSO')";

    private final ProductSpecService products;
    private final ProductStandardService standards;
    private final ProductStandards checks;

    @GetMapping("/products")
    public List<ProductSpecService.ProductRow> products() {
        return products.list();
    }

    /** 其他规格的配方行：原料按主规格折算好。 */
    @GetMapping("/products/{specItemId}/formula-lines")
    public List<BomLineReq> formulaLines(@PathVariable Long specItemId) {
        FormulaAccess.require();
        return products.formulaLines(specItemId);
    }

    @PostMapping("/products/{mainId}/specs")
    @PreAuthorize(QSO)
    public void link(@PathVariable Long mainId, @Valid @RequestBody ProductSpecService.LinkReq req) {
        products.link(mainId, req);
    }

    @PostMapping("/products/{mainId}/specs/{specId}/unlink")
    @PreAuthorize(QSO)
    public void unlink(@PathVariable Long mainId, @PathVariable Long specId, @Valid @RequestBody ProductSpecService.UnlinkReq req) {
        products.unlink(mainId, specId, req);
    }

    @GetMapping("/standards")
    public List<ProductStandards.Row> standards() {
        return checks.all();
    }

    @GetMapping("/standards/{id}")
    public StandardView standard(@PathVariable Long id) {
        FormulaAccess.require();
        return standards.get(id);
    }

    @GetMapping("/products/{fgItemId}/standards")
    public List<StandardView> versions(@PathVariable Long fgItemId) {
        FormulaAccess.require();
        return standards.versionsOf(fgItemId);
    }

    @GetMapping("/standards/process-options")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','MASTER_DATA','RD','RA')")
    public List<ProductStandardService.ProcessOption> processOptions() {
        return standards.processOptions();
    }

    @PostMapping("/standards")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','QA','QSO','RD','RA')")
    public StandardView create(@Valid @RequestBody ProductStandardService.CreateReq req,
            @org.springframework.web.bind.annotation.RequestParam(required=false) Long changeId) {
        return standards.create(req,changeId);
    }

    @PostMapping("/standards/{id}/approve")
    @PreAuthorize(QSO)
    public StandardView approve(@PathVariable Long id, @Valid @RequestBody ProductStandardService.ApproveReq req) {
        return standards.approve(id, req);
    }

    @PostMapping("/standards/{id}/reject")
    @PreAuthorize(QSO)
    public StandardView reject(@PathVariable Long id, @Valid @RequestBody ProductStandardService.NoteReq req) {
        return standards.reject(id, req);
    }
}
