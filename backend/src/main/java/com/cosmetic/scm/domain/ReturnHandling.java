package com.cosmetic.scm.domain;

/** 不合格成品退回受托厂以后怎么处理。 */
public enum ReturnHandling {
    DESTROY("受托厂销毁"),
    OTHER("受托厂另行处理");

    private final String label;

    ReturnHandling(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
