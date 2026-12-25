package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 起订量和订货倍数，纯规则。一次订的数量不少于起订量，并且是订货倍数（整箱、整桶）的整数倍；没登记的为空，不限制。
 * 前端 utils/supplyTerms.js 的算法要一致。
 */
public record OrderLot(BigDecimal min, BigDecimal multiple) {

    public static final OrderLot ANY = new OrderLot(null, null);

    /** 没登记订货倍数时用默认的取整单位。 */
    public OrderLot orMultiple(BigDecimal fallback) {
        return positive(multiple) ? this : new OrderLot(min, fallback);
    }

    /** 需要这么多，实际要订多少；不需要时为 0。 */
    public BigDecimal roundUp(BigDecimal need) {
        if (need == null || need.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal qty = positive(min) ? need.max(min) : need;
        return positive(multiple) ? qty.divide(multiple, 0, RoundingMode.UP).multiply(multiple)
                : qty.setScale(4, RoundingMode.UP).stripTrailingZeros();
    }

    /** 这个数量有哪些不合，没有时为空。只作提醒，不拦下单。 */
    public List<String> problems(BigDecimal qty, String unit) {
        List<String> out = new ArrayList<>();
        if (qty == null || qty.signum() <= 0) {
            return out;
        }
        if (positive(min) && qty.compareTo(min) < 0) {
            out.add("低于起订量 " + text(min, unit));
        }
        if (positive(multiple) && qty.remainder(multiple).signum() != 0) {
            out.add("不是 " + text(multiple, unit) + "的整数倍");
        }
        return out;
    }

    private static boolean positive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }

    private static String text(BigDecimal v, String unit) {
        return v.stripTrailingZeros().toPlainString() + (unit == null || unit.isBlank() ? "" : " " + unit);
    }
}
