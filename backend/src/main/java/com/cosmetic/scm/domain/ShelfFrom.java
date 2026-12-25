package com.cosmetic.scm.domain;

/** 分段委托的成品有效期从哪天算，质量安全负责人在采购规则页选。 */
public enum ShelfFrom {
    BULK("料体配制日期"),
    FILLING("灌装日期");

    private final String label;

    ShelfFrom(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
