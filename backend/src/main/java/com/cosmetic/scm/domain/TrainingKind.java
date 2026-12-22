package com.cosmetic.scm.domain;

/** 培训类型。入职、调岗培训考核合格后才能上岗（GMP 第十条）。 */
public enum TrainingKind {
    ONBOARD("入职培训"),
    TRANSFER("调岗培训"),
    ANNUAL("年度培训"),
    OTHER("其他培训");

    private final String label;

    TrainingKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
