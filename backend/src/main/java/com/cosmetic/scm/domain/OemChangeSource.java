package com.cosmetic.scm.domain;

/** 怎么知道受托生产企业变了。 */
public enum OemChangeSource {
    FACTORY_NOTICE("受托厂告知"),
    SUPERVISION("监督检查发现"),
    QUALITY_EVENT("质量问题或投诉"),
    AUTHORITY("监管部门公告"),
    OTHER("其他");

    private final String label;

    OemChangeSource(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
