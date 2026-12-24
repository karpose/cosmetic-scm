package com.cosmetic.scm.domain;

/** 到货签收、寄存物料对账由谁登记：受托厂在门户填，或品牌方照受托厂的书面资料登记 */
public enum FactoryRecordMethod {
    PORTAL("门户提交"),
    OFFLINE("线下登记");

    private final String label;

    FactoryRecordMethod(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
