package com.cosmetic.scm.domain;

/** 原料资料状态。签批后的才参与配方校验。 */
public enum RawMaterialStatus {
    PENDING("待签批"),
    APPROVED("使用中"),
    REJECTED("已退回"),
    RETIRED("已停用");

    private final String label;

    RawMaterialStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
