package com.cosmetic.scm.domain;

/** 自查的方面（《化妆品不良反应监测管理办法》第二十六条） */
public enum CauseCheckAspect {
    MATERIAL("产品原料"),
    FORMULA("配方"),
    PROCESS("生产工艺"),
    QUALITY("生产质量管理"),
    STORAGE("贮存运输");

    private final String label;

    CauseCheckAspect(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
