package com.cosmetic.scm.domain;

/** 注册备案的申请类别。三种在提交前都要审核（主体责任规定第十六条） */
public enum FilingApplyKind {
    INITIAL("首次"),
    CHANGE("变更"),
    RENEWAL("延续");

    private final String label;

    FilingApplyKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
