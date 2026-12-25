package com.cosmetic.scm.domain;

/** 和物料供应商签的文本。 */
public enum SupplierContractKind {
    PURCHASE("采购合同"),
    QUALITY("质量协议");

    private final String label;

    SupplierContractKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
