package com.cosmetic.scm.domain;

/** 受托厂承诺的交期晚于计划，或者比上次承诺的晚，是什么原因。 */
public enum DelayCause {
    BRAND_SUPPLY("品牌方供料晚到"),
    MATERIAL("代采物料没到"),
    CAPACITY("产能或排期"),
    EQUIPMENT("设备故障"),
    QUALITY("返工或复检"),
    OTHER("其他");

    private final String label;

    DelayCause(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
