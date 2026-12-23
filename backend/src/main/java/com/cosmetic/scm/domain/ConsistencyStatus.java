package com.cosmetic.scm.domain;

/** 生产一致性审核的状态 */
public enum ConsistencyStatus {
    PENDING("待审核"),
    PASSED("一致"),
    FAILED("不一致"),
    WITHDRAWN("已撤回");

    private final String label;

    ConsistencyStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
