package com.cosmetic.scm.domain;

/** 在库定期检查范围：成品、原包材与半成品、全部。 */
public enum StockCheckScope {
    FG("成品"),
    MATERIAL("原包材与半成品"),
    ALL("全部");

    private final String label;

    StockCheckScope(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
