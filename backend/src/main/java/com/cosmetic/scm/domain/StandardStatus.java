package com.cosmetic.scm.domain;

/** 产品执行的标准的状态。哪一版是现行的看注册备案，不在这里记 */
public enum StandardStatus {
    PENDING("待签批"),
    APPROVED("已签批"),
    REJECTED("已退回");

    private final String label;

    StandardStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
