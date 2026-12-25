package com.cosmetic.scm.supplierreturn;

import java.util.List;

import com.cosmetic.scm.supplierreturn.SupplierReturnService.ReturnView;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 供应商换货：采购改为换货、登记回复、不再换货，供应商在门户回复。收货在 purchase 模块。查看不含金额，所有内部岗位都能看。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ReplacementController {

    private static final String BUYER = "hasAnyRole('ADMIN','PURCHASE')";

    private final ReplacementService replacements;

    @GetMapping("/supplier-returns/replacements")
    public List<ReturnView> open() {
        return replacements.open();
    }

    @PostMapping("/supplier-returns/{id}/replacement")
    @PreAuthorize(BUYER)
    public ReturnView start(@PathVariable Long id, @Valid @RequestBody ReplacementService.StartReq req) {
        return replacements.start(id, req);
    }

    @PostMapping("/supplier-returns/{id}/replacement/reply")
    @PreAuthorize(BUYER)
    public ReturnView registerReply(@PathVariable Long id, @Valid @RequestBody ReplacementService.ReplyReq req) {
        return replacements.registerReply(id, req);
    }

    @PostMapping("/supplier-returns/{id}/replacement/give-up")
    @PreAuthorize(BUYER)
    public ReturnView giveUp(@PathVariable Long id, @Valid @RequestBody ReplacementService.GiveUpReq req) {
        return replacements.giveUp(id, req);
    }

    /** 供应商门户：回复换货什么时候到，只能回复本单位的。 */
    @PostMapping("/portal/supplier/returns/{id}/replacement")
    public ReturnView reply(@PathVariable Long id, @Valid @RequestBody ReplacementService.ReplyReq req) {
        return replacements.reply(id, req);
    }
}
