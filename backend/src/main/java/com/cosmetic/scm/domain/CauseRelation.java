package com.cosmetic.scm.domain;

/** 投诉和产品质量的关系 */
public enum CauseRelation {
    RELATED("有关"),
    POSSIBLE("可能有关"),
    UNRELATED("无关"),
    UNKNOWN("无法判定");

    private final String label;

    CauseRelation(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
