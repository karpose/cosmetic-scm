package com.cosmetic.scm.domain;

/** 工艺路线版本：提交后由质量安全负责人签批，生效的才写进当前工艺路线。 */
public enum RoutingStatus {
    PENDING("待签批"),
    EFFECTIVE("生效"),
    SUPERSEDED("已被代替"),
    REJECTED("已退回"),
    WITHDRAWN("已撤回");

    private final String label;

    RoutingStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
