package com.cosmetic.scm.domain;

/** 标签审核逐项结果 */
public enum LabelCheckResult {
    PASS("符合"),
    FIX("要修改"),
    NA("本包材不标注");

    private final String label;

    LabelCheckResult(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
