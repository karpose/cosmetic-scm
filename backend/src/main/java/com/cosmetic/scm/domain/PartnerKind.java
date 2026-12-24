package com.cosmetic.scm.domain;

/** 往来单位类型 */
public enum PartnerKind {
    SUPPLIER("物料供应商"),
    OEM("受托生产企业"),
    OWN_FACTORY("自有工厂"),
    CUSTOMER("客户渠道");

    private final String label;

    PartnerKind(String label) {
        this.label = label;
    }

    /** 要经质量部审核才能列入合格名录的单位。自有工厂和客户没有审核流程。 */
    public boolean audited() {
        return this == SUPPLIER || this == OEM;
    }

    public String getLabel() {
        return label;
    }
}
