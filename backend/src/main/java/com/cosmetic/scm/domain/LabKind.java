package com.cosmetic.scm.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 谁做的检验或评价。系统不核实机构资质，由登记人和签批人核对。 */
@Getter
@RequiredArgsConstructor
public enum LabKind {
    REGISTERED("化妆品注册和备案检验机构"),
    OTHER("其他评价机构"),
    SELF("本企业或受托生产企业自行开展");

    private final String label;
}
