package com.cosmetic.scm.domain;

/** 严重程度 */
public enum Severity {
    NORMAL("一般"),
    SERIOUS("严重"),
    /** 可能引发较大社会影响：同一化妆品在一定区域内引发较大社会影响或者造成多人严重损害 */
    SOCIAL("可能引发较大社会影响");

    private final String label;

    Severity(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
