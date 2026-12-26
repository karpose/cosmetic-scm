package com.cosmetic.scm.domain;

/** 采购申请的状态。批准以后下了多少、到了多少按关联的采购单算，不另存。 */
public enum RequestStatus {
    PENDING("待批准"),
    APPROVED("已批准"),
    /** 退回给申请人，改好可以重新提交。 */
    RETURNED("已退回"),
    /** 全部到货。 */
    DONE("已到齐"),
    /** 采购写明原因，剩下的不买了。 */
    CLOSED("已关闭"),
    /** 申请人撤回。 */
    CANCELLED("已撤回");

    private final String label;

    RequestStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
