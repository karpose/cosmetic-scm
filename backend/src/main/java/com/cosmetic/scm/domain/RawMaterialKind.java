package com.cosmetic.scm.domain;

/** 原料的构成。复配原料要列明组分和含量，香精可以不列（《化妆品注册备案资料管理规定》第二十九条）。 */
public enum RawMaterialKind {
    SINGLE("单一成分"),
    COMPOUND("复配原料"),
    FRAGRANCE("香精"),
    WATER("生产用水");

    private final String label;

    RawMaterialKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
