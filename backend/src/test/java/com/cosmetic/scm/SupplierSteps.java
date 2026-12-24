package com.cosmetic.scm;

import java.time.LocalDate;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.AuditType;
import com.cosmetic.scm.qms.SupplierAuditService;
import com.cosmetic.scm.security.AppUser;

import org.springframework.stereotype.Component;

/** 新建的供应商和受托厂要经质量部审核合格才能下单，测试共用这一步。 */
@Component
@RequiredArgsConstructor
public class SupplierSteps {

    private final SupplierAuditService audits;
    private final TimeProvider time;

    /** 登记一次今天的合格审核，列入合格名录。 */
    public Long qualify(Long partnerId) {
        audit(partnerId, time.today(), AuditResult.PASS);
        return partnerId;
    }

    public void audit(Long partnerId, LocalDate on, AuditResult result) {
        AppUser qa = new AppUser();
        qa.setUsername("qa1");
        qa.setDisplayName("质量部");
        // 受托厂要分别填体系和产能；供应商填了也不保存
        audits.create(new SupplierAuditService.AuditReq(partnerId, on, AuditType.ROUTINE, null, result,
                result == AuditResult.PASS ? null : "测试发现的问题", "测试审核员", on.plusYears(1), "不校验",
                result, "测试：体系评估", result, "测试：产能评估"), qa);
    }
}
