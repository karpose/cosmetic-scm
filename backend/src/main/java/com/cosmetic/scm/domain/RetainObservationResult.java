package com.cosmetic.scm.domain;

/** 留样观察结果（检查要点委托生产版第 16 项）。 */
public enum RetainObservationResult {
    NORMAL("正常"),
    /** 外观、色泽、气味、包装或标签发现异常，疑似变质。 */
    ABNORMAL("异常");

    private final String label;

    RetainObservationResult(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
