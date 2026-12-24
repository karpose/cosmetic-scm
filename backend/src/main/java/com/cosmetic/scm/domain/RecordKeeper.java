package com.cosmetic.scm.domain;

/** 委托方提供物料时，进货查验记录按合同由谁保存（检查要点委托生产版第 18 项第 2 点）。 */
public enum RecordKeeper {
    BRAND("委托方保存"),
    OEM("受托方保存"),
    BOTH("双方各存一份");

    private final String label;

    RecordKeeper(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
