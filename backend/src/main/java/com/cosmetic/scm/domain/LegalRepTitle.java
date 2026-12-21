package com.cosmetic.scm.domain;

/** 《企业落实化妆品质量安全主体责任监督管理规定》第五条：法定代表人（或者主要负责人）。 */
public enum LegalRepTitle {
    LEGAL_REP("法定代表人"),
    PRINCIPAL("主要负责人");

    private final String label;

    LegalRepTitle(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
