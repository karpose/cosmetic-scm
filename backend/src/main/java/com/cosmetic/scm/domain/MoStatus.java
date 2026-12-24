package com.cosmetic.scm.domain;

/** 生产单状态 */
public enum MoStatus {
    PLANNED("已计划"),
    ISSUED("已发料"),
    COMPLETED("已完工"),
    CANCELLED("已取消"),
    /** 已发料、整批在工厂报废：料已用掉，没有成品批次。 */
    SCRAPPED("整批报废");

    private final String label;

    MoStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
