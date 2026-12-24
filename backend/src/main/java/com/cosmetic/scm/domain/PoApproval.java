package com.cosmetic.scm.domain;

/** 采购单的审批状态，和收货状态（PoStatus）分开。 */
public enum PoApproval {
    NONE("不用审批"),
    PENDING("待审批"),
    APPROVED("已审批"),
    REJECTED("已退回");

    private final String label;

    PoApproval(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
