package com.cosmetic.scm.domain;

/** 自产余料退库申请。单子取消或整批报废时没处理完的自动关闭。 */
public enum MaterialReturnStatus {
    PENDING("待质量确认"),
    ACCEPTED("已退回库存"),
    REJECTED("不能退回"),
    CLOSED("已关闭");

    private final String label;

    MaterialReturnStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
