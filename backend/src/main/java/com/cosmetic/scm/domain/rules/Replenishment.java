package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 补货计算（再订货点法），纯规则，不依赖框架：
 * <pre>
 *   日均需求   = 观察期出库量 / 观察天数
 *   安全库存   = 日均需求 × 安全天数
 *   再订货点   = 日均需求 × 交付周期天数 + 安全库存
 *   预计可用   = 在库可售 + 在途（待放行、在制、未到货采购）
 *   预计可用 < 再订货点 时，要补 = 再订货点 + 日均需求 × 覆盖天数 − 预计可用
 *   建议量     = 要补的数量，不足起订量的补到起订量，再按订货倍数向上取整（{@link OrderLot}）
 * </pre>
 * 没有历史需求时不建议补货（日均为 0）。
 */
public final class Replenishment {

    private Replenishment() {
    }

    public record Params(int windowDays, int leadDays, int safetyDays, int coverDays) {
        public Params {
            if (windowDays <= 0 || leadDays < 0 || safetyDays < 0 || coverDays < 0) {
                throw new IllegalArgumentException("观察天数须大于 0，其余天数不能为负");
            }
        }
    }

    /**
     * @param daysOfSupply 预计可用还能卖多少天；没有需求时为 null
     * @param need         取整之前要补的数量，不用补时为 0
     */
    public record Result(BigDecimal dailyDemand, BigDecimal safetyStock, BigDecimal reorderPoint, BigDecimal projected,
                         BigDecimal suggested, Integer daysOfSupply, boolean belowReorderPoint, BigDecimal need) {
    }

    public static Result calc(BigDecimal shippedInWindow, BigDecimal available, BigDecimal pipeline, Params p, OrderLot lot) {
        BigDecimal daily = nz(shippedInWindow).divide(BigDecimal.valueOf(p.windowDays()), 4, RoundingMode.HALF_UP);
        return calcFromDaily(daily, available, pipeline, p, lot);
    }

    /** 日均需求由外部给出（如按预测算出的未来日均），其余算法相同。 */
    public static Result calcFromDaily(BigDecimal daily, BigDecimal available, BigDecimal pipeline, Params p, OrderLot lot) {
        BigDecimal safety = daily.multiply(BigDecimal.valueOf(p.safetyDays())).setScale(0, RoundingMode.UP);
        BigDecimal reorder = daily.multiply(BigDecimal.valueOf(p.leadDays())).setScale(0, RoundingMode.UP).add(safety);
        BigDecimal projected = nz(available).add(nz(pipeline));
        Integer days = daily.signum() == 0 ? null : projected.divide(daily, 0, RoundingMode.DOWN).intValue();
        boolean below = daily.signum() > 0 && projected.compareTo(reorder) < 0;
        BigDecimal need = below ? reorder.add(daily.multiply(BigDecimal.valueOf(p.coverDays()))).subtract(projected) : BigDecimal.ZERO;
        return new Result(daily, safety, reorder, projected, lot.roundUp(need), days, below, need);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
