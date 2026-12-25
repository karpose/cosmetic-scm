package com.cosmetic.scm.domain;

/** 物料供应商哪方面变了。 */
public enum SupplierChangeType {
    LICENSE("证照和资质"),
    SITE("生产场地"),
    PROCESS("生产工艺"),
    SPEC("物料组成或质量规格"),
    MAKER("生产企业或产地"),
    SYSTEM("质量管理体系"),
    VIOLATION("被处罚或抽检不合格"),
    OTHER("其他");

    private final String label;

    SupplierChangeType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
