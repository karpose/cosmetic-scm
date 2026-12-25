package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;

/**
 * 受托厂综合评分：成品合格 40、交付准时 30、用料 10、审核 20。只作展示，不拦下单，也不给受托厂看。
 * 没有数据的项不计，其余按比例放大，等级线和供应商评分一致（{@link SupplierScore}）。
 * 权重和超耗比例是默认值，要质量部确认。
 */
public final class FactoryScore {

    /** 任何一种品牌供料比理论用量多出这个比例，这张单算超耗。和“净发料少于理论 95% 要说明”对称。 */
    public static final BigDecimal OVERUSE_PCT = new BigDecimal("5");

    private static final double QUALITY_WEIGHT = 40;
    private static final double DELIVERY_WEIGHT = 30;
    private static final double MATERIAL_WEIGHT = 10;
    private static final double AUDIT_WEIGHT = 20;

    private FactoryScore() {
    }

    /**
     * @param judged   已经有结论的成品批次数，整批报废的单子也算一批
     * @param failed   其中不合格和整批报废的
     * @param due      已完工的和超期没完工的委托单数
     * @param onTime   其中准时的
     * @param measured 能比出用料的完工委托单数
     * @param overused 其中超耗的
     * @return 没有任何数据时返回 null
     */
    public static SupplierScore.Result of(long judged, long failed, long due, long onTime, long measured, long overused, SupplierScore.AuditLevel audit) {
        SupplierScore.Points p = new SupplierScore.Points();
        p.add(QUALITY_WEIGHT, judged - failed, judged);
        p.add(DELIVERY_WEIGHT, onTime, due);
        p.add(MATERIAL_WEIGHT, measured - overused, measured);
        p.add(AUDIT_WEIGHT, audit);
        return p.result();
    }

    public static boolean overused(BigDecimal variancePct) {
        return variancePct != null && variancePct.compareTo(OVERUSE_PCT) > 0;
    }
}
