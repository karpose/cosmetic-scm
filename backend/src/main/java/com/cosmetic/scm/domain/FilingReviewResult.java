package com.cosmetic.scm.domain;

/** 注册备案资料逐项审核的结果 */
public enum FilingReviewResult {
    PASS("符合"),
    FIX("要整改"),
    NA("不适用");

    private final String label;

    FilingReviewResult(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
