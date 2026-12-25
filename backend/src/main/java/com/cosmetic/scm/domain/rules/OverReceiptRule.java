package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 采购超收：一行累计最多能收多少。 */
public final class OverReceiptRule {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private OverReceiptRule() {
    }

    /** 订购数量加上允许超收的百分比，算不尽的舍去。 */
    public static BigDecimal limit(BigDecimal ordered, BigDecimal pct) {
        return ordered.multiply(HUNDRED.add(pct)).divide(HUNDRED, 4, RoundingMode.DOWN);
    }

    /** 还能收多少，不会是负数。 */
    public static BigDecimal receivable(BigDecimal ordered, BigDecimal received, BigDecimal pct) {
        return limit(ordered, pct).subtract(received).max(BigDecimal.ZERO);
    }
}
