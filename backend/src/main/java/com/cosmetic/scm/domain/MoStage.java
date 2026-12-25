package com.cosmetic.scm.domain;

/** 生产单（和委托合同里的一个成品）做哪些工序。分段委托的，配制料体和灌装包装是两张单，可以是两家受托厂。 */
public enum MoStage {
    WHOLE("全部工序"),
    BULK("料体配制"),
    FILLING("灌装和包装");

    private final String label;

    MoStage(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /** 合同委托了全部工序的，分段的单子也算有依据。 */
    public boolean includes(MoStage other) {
        return this == WHOLE || this == other;
    }
}
