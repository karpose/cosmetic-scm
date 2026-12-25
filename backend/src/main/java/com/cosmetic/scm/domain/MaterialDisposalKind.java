package com.cosmetic.scm.domain;

/** 留在受托厂的余料怎么处理 */
public enum MaterialDisposalKind {
    RETURN("退回自有仓"),
    DESTROY("销毁");

    private final String label;

    MaterialDisposalKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
