package com.cosmetic.scm;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.attachment.Attachment;
import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.plm.FormulaService;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.support.BusinessTime;

import org.springframework.stereotype.Component;

/** 要有生效配方、要有附件才能签批的测试共用的准备动作。 */
@Component
@RequiredArgsConstructor
public class PlmSteps {

    private final FormulaService formulas;
    private final AttachmentRepository attachments;

    /** 把录入或导入后待签批的首版配方全部签批生效，返回签批了几个。 */
    public int approveFirst() {
        AppUser qso = new AppUser();
        qso.setUsername("qso1");
        qso.setDisplayName("质量安全负责人");
        return formulas.approveFirst(formulas.pendingFirst().stream().map(FormulaService.FirstVersionRow::id).toList(), qso);
    }

    /** 只写附件记录，不写文件：签批只看有没有附件。 */
    public void attach(OwnerType type, Long id) {
        Attachment a = new Attachment();
        a.setOwnerType(type);
        a.setOwnerId(id);
        a.setFileName("测试.pdf");
        a.setContentType("application/pdf");
        a.setSizeBytes(4);
        a.setSha256("0".repeat(64));
        a.setStorageKey("test/" + UUID.randomUUID() + ".pdf");
        a.setUploadedBy("qa1");
        a.setUploadedAt(BusinessTime.now());
        attachments.save(a);
    }
}
