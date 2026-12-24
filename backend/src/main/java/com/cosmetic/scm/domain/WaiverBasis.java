package com.cosmetic.scm.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 免于提交检验报告的依据。条件是否满足由登记人写明、质量安全负责人签批，系统只挡明确不能用的。 */
@Getter
@RequiredArgsConstructor
public enum WaiverBasis {
    GENERAL_ASSESSED("普通化妆品：生产企业都有质量管理体系资质，安全评估能充分确认安全", "《化妆品注册备案资料管理规定》第三十三条第（二）项"),
    SPECIAL_ASSESSED("烫发、非氧化型染发、仅物理遮盖的祛斑美白产品：生产企业有质量管理体系资质，安全评估能充分确认安全", "2026 年第 70 号公告第二条"),
    NOT_REQUIRED("按检验工作规范，这类产品不需要做", "《化妆品注册和备案检验工作规范》");

    private final String label;
    private final String basis;
}
