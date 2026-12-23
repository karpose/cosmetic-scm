package com.cosmetic.scm.domain;

/** 有因启动自查状态 */
public enum CauseCheckStatus {
    OPEN("自查中"),
    SUBMITTED("待批准"),
    APPROVED("已批准，整改中"),
    CLOSED("已解除控制"),
    CANCELLED("已作废");

    private final String label;

    CauseCheckStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
