package com.cosmetic.scm.domain;

/** 普通化妆品年度报告的状态 */
public enum AnnualReportStatus {
    REVIEWING("待审核"),
    REJECTED("待整改"),
    APPROVED("审核通过，待提交"),
    SUBMITTED("已提交"),
    VOID("已作废");

    private final String label;

    AnnualReportStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
