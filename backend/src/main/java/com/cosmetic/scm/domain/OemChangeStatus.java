package com.cosmetic.scm.domain;

/** 受托生产企业条件变化的评估状态。 */
public enum OemChangeStatus {
    PENDING("待评估"),
    SATISFIED("仍满足委托需要"),
    CONDITIONAL("整改后满足"),
    STOPPED("停止委托"),
    RESUMED("已恢复委托"),
    CANCELLED("已撤回");

    private final String label;

    OemChangeStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
