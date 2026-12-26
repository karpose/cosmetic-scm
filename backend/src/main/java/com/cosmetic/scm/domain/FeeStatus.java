package com.cosmetic.scm.domain;

/** 采购杂费的状态。审批以后有没有进对账单看 statementId，不另设状态。 */
public enum FeeStatus {
    PENDING("待审批"),
    APPROVED("待对账"),
    CANCELLED("已作废");

    private final String label;

    FeeStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
