package com.cosmetic.scm.domain;

/** 产品执行的标准里指标的类别（《化妆品注册备案资料管理规定》附15 表2、表3） */
public enum StandardSection {
    SENSORY("感官指标"),
    MICRO_CHEM("微生物和理化指标");

    private final String label;

    StandardSection(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
