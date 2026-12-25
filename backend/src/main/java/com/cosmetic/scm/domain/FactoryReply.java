package com.cosmetic.scm.domain;

/** 受托厂对委托单某一版的回复。 */
public enum FactoryReply {
    CONFIRMED("已接单"),
    DISPUTED("有异议");

    private final String label;

    FactoryReply(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
