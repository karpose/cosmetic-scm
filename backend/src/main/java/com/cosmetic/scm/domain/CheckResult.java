package com.cosmetic.scm.domain;

/** 来料验收一项的结果。 */
public enum CheckResult {
    OK("符合"),
    ISSUE("不符"),
    NA("不适用");

    private final String label;

    CheckResult(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
