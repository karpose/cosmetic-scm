package com.cosmetic.scm.domain;

/** 受托厂扣款的状态。进了对账单的仍是已确认，看有没有对账单。 */
public enum ChargeStatus {
    PENDING("待受托厂确认"),
    CONFIRMED("已确认"),
    DISPUTED("受托厂有异议"),
    CANCELLED("已作废");

    private final String label;

    ChargeStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
