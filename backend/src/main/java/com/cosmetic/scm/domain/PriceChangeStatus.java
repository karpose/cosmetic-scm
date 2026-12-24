package com.cosmetic.scm.domain;

/** 采购单改价申请的状态。 */
public enum PriceChangeStatus {
    PENDING("待签批"),
    APPROVED("已同意"),
    REJECTED("已退回");

    private final String label;

    PriceChangeStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
