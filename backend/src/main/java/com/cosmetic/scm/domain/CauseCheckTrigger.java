package com.cosmetic.scm.domain;

/** 有因启动自查的原因（主体责任规定第十九条） */
public enum CauseCheckTrigger {
    SAMPLING("抽样检验结果不符合规定"),
    ADVERSE("严重或可能引发较大社会影响的不良反应"),
    OTHER("其他涉及产品质量安全的情形");

    private final String label;

    CauseCheckTrigger(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
