package com.cosmetic.scm.domain;

/** 生产一致性审核的时机，由系统按这个成品在这家有没有开始生产过判断 */
public enum ConsistencyKind {
    FIRST("首次生产前"),
    PERIODIC("回顾性");

    private final String label;

    ConsistencyKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
