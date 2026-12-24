package com.cosmetic.scm.domain;

/** 备案进度。资料先由质量安全负责人审核通过，才能登记提交 */
public enum FilingStatus {
    REVIEWING("待审核"),
    REJECTED("待整改"),
    APPROVED("审核通过，待提交"),
    SUBMITTED("已提交"),
    FILED("已备案 / 注册"),
    WITHDRAWN("已撤回"),
    /** 完成以后又注销、被撤销或取消，这个成品不能再生产和上市。 */
    CANCELLED("已注销");

    private final String label;

    FilingStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /** 还在办理，没有完成也没有撤回。 */
    public boolean isOpen() {
        return this == REVIEWING || this == REJECTED || this == APPROVED || this == SUBMITTED;
    }
}
