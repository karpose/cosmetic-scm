package com.cosmetic.scm.domain;

/** 采购单变更的状态。 */
public enum PoChangeStatus {
    PENDING("待审批"),
    APPLIED("已生效"),
    REJECTED("已退回");

    private final String label;

    PoChangeStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
