package com.cosmetic.scm.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 注册备案要的产品检验报告，《化妆品注册备案资料管理规定》第三十三条。人体功效试验按功效宣称登记，不在这里。 */
@Getter
@RequiredArgsConstructor
public enum TestCategory {
    MICRO_CHEM("微生物与理化检验"),
    TOXICOLOGY("毒理学试验"),
    HUMAN_SAFETY("人体安全性试验");

    private final String label;
}
