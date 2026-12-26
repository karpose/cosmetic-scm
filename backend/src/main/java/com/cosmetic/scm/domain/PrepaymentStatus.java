package com.cosmetic.scm.domain;

/** 预付款的状态。付款以后抵扣、退回多少看金额，不另设状态。 */
public enum PrepaymentStatus {
    PENDING("待审批"),
    APPROVED("待付款"),
    PAID("已付款"),
    CANCELLED("已作废");

    private final String label;

    PrepaymentStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
