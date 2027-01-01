package com.cosmetic.scm.domain;

/** 库存作业单状态：盘点调整可进入待复核，经复核通过后改账生效。 */
public enum InvDocStatus {
    PENDING_APPROVAL("待复核"),
    COMPLETED("已完成"),
    REJECTED("已驳回");

    private final String label;

    InvDocStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
