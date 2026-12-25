package com.cosmetic.scm.domain;

/** 怎么知道供应商有变化的。 */
public enum SupplierChangeSource {
    NOTICE("供应商告知"),
    AUDIT("审核发现"),
    INCOMING("来料或质量问题"),
    AUTHORITY("监管部门公告"),
    OTHER("其他");

    private final String label;

    SupplierChangeSource(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
