package com.cosmetic.scm.domain;

/** 召回向监管部门报告的类型（GMP 第六十三条第三款）。列宽 12。 */
public enum RecallReportKind {
    PLAN("召回计划"),
    PROGRESS("进展报告"),
    SUMMARY("召回总结");

    private final String label;

    RecallReportKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
