package com.cosmetic.scm.domain;

/** 质量管理措施，按《化妆品注册备案资料管理规定》附16 的备注列；写明“包括但不限于”，所以有“其他” */
public enum ControlMeasure {
    BATCH_TEST("产品逐批检验"),
    FULL_TEST("全项检验"),
    MATERIAL("原料相关指标控制"),
    PROCESS("生产工艺流程管控"),
    OTHER("其他");

    private final String label;

    ControlMeasure(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
