package com.cosmetic.scm.domain;

/** 召回停产通知受托厂的方式。PORTAL 是受托厂自己在门户确认，其余由质量部门登记。 */
public enum StopNoticeMethod {
    PORTAL("门户确认"),
    PHONE("电话"),
    WRITTEN("书面或邮件"),
    ON_SITE("当面");

    private final String label;

    StopNoticeMethod(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
