package com.cosmetic.scm.domain;

/** 部门落实质量安全责任制的评估结果。 */
public enum DeptDutyResult {
    DONE("落实"),
    PARTIAL("部分落实"),
    NOT_DONE("没有落实");

    private final String label;

    DeptDutyResult(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
