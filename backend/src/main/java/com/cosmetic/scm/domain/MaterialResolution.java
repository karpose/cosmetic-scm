package com.cosmetic.scm.domain;

/** 到货差异、对账差异的处理方式。列宽 10 */
public enum MaterialResolution {
    LOSS("登记损耗"),
    ADJUST("按实盘调整账面"),
    EXPLAINED("核实说明");

    private final String label;

    MaterialResolution(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
