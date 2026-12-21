package com.cosmetic.scm.domain;

/** 留样观察看了哪些方面。只是记录，系统不规定必须看哪几项，以企业的留样管理制度为准。 */
public enum RetainCheck {
    APPEARANCE("外观性状"),
    COLOR("色泽"),
    ODOR("气味"),
    SEAL("包装密封"),
    LABEL("标签");

    private final String label;

    RetainCheck(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
