package com.cosmetic.scm.domain;

/** 采购杂费的种类。 */
public enum FeeKind {
    FREIGHT("运费"),
    MOULD("模具费"),
    PLATE("制版费"),
    SAMPLE("打样费"),
    TEST("检测费"),
    OTHER("其他费用");

    private final String label;

    FeeKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
