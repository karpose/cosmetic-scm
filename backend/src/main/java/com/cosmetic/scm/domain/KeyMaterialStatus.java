package com.cosmetic.scm.domain;

/** 关键原料目录里一条记录的状态。 */
public enum KeyMaterialStatus {
    PENDING("待签批"),
    APPROVED("在目录内"),
    REJECTED("已退回"),
    RETIRED("已移出");

    private final String label;

    KeyMaterialStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
