package com.cosmetic.scm.domain;

/** 供应商条件变化的评估。 */
public enum SupplierChangeStatus {
    PENDING("待评估"),
    NO_IMPACT("不影响供货"),
    CORRECT("需要整改"),
    REAUDIT("需要重新审核"),
    CANCELLED("已撤回");

    private final String label;

    SupplierChangeStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
