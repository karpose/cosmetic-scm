package com.cosmetic.scm.domain;

/** 采购合同里要写明的约定（《化妆品生产质量管理规范》第二十八条第一款），可以分别写在采购合同和质量协议里。 */
public enum SupplierContractTerm {
    SPEC("物料验收标准"),
    LIABILITY("双方质量责任");

    private final String label;

    SupplierContractTerm(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
