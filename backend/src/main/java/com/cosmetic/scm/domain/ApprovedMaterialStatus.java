package com.cosmetic.scm.domain;

/** 合格物料供应商名录里一条记录的状态。 */
public enum ApprovedMaterialStatus {
    PENDING("待签批"),
    APPROVED("在名录内"),
    REJECTED("已退回"),
    RETIRED("已移出");

    private final String label;

    ApprovedMaterialStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
