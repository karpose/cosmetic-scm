package com.cosmetic.scm.domain;

/** 受托厂扣款的种类。 */
public enum ChargeKind {
    FEE("冲减加工费"),
    MATERIAL("物料损失"),
    OVERUSE("物料超耗"),
    OTHER("其他");

    private final String label;

    ChargeKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
