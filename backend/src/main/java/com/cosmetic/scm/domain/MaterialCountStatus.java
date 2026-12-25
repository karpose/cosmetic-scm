package com.cosmetic.scm.domain;

/** 寄存物料对账的状态。列宽 10 */
public enum MaterialCountStatus {
    MATCHED("相符"),
    PENDING("差异待处理"),
    RESOLVED("差异已处理");

    private final String label;

    MaterialCountStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
