package com.cosmetic.scm.domain;

/** 年度培训计划状态。 */
public enum TrainingPlanStatus {
    DRAFT("编制中"),
    SUBMITTED("待批准"),
    APPROVED("已批准");

    private final String label;

    TrainingPlanStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
