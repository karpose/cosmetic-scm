package com.cosmetic.scm.domain;

/** 指定人员的职责 */
public enum VigilanceDuty {
    COMPLAINT("投诉处理"),
    ADVERSE("不良反应监测");

    private final String label;

    VigilanceDuty(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
