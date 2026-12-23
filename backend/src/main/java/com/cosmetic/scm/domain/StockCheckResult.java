package com.cosmetic.scm.domain;

/** 在库成品检查的结果。超过使用期限由系统按有效期判定，其余由检查人填。 */
public enum StockCheckResult {
    NORMAL("正常"),
    ABNORMAL("异常"),
    EXPIRED("超过使用期限");

    private final String label;

    StockCheckResult(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
