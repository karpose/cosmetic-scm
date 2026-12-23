package com.cosmetic.scm.domain;

/** 受托生产企业哪方面变了。方便归类，清单由质量部确认，说不清的选其他并写在说明里。 */
public enum OemChangeType {
    LICENSE("生产许可和资质"),
    SITE("生产场地"),
    EQUIPMENT("设施设备"),
    PERSONNEL("质量安全负责人等关键人员"),
    PROCESS("生产工艺"),
    QUALITY("质量管理体系"),
    CAPACITY("产能和人手"),
    VIOLATION("被处罚或抽检不合格"),
    OTHER("其他");

    private final String label;

    OemChangeType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
