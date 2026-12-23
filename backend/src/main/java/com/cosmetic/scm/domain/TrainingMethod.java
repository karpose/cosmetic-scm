package com.cosmetic.scm.domain;

/** 培训方式。 */
public enum TrainingMethod {
    LECTURE("面授"),
    ONLINE("线上"),
    PRACTICE("现场实操"),
    SELF_STUDY("自学"),
    EXTERNAL("外部培训");

    private final String label;

    TrainingMethod(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
