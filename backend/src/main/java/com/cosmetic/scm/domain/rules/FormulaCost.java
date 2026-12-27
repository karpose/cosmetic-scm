package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 每件成品的原料成本，另按每公斤料体折算。不含包材、损耗和加工费。
 * 有原料缺单价或用量时照样把能算的加起来，complete 为 false，不能当成完整的成本。纯函数。
 */
public final class FormulaCost {

    /** 配方单耗存 6 位小数，按含量换算时按同样的精度，和保存后的配方一致。 */
    public static final int QTY_SCALE = 6;

    private static final int MONEY_SCALE = 4;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private FormulaCost() {
    }

    /** 一种原料：qtyPer 每件用量，unitPrice 元 / 物料单位，任一为空表示这一行算不出来。 */
    public record Line(BigDecimal qtyPer, BigDecimal unitPrice) {
    }

    /**
     * amounts、sharePct 和输入逐行对应，算不出的行为空；sharePct 是占已算出原料成本的百分比。
     * rawPerKg：原料成本按净含量折算到每公斤料体，不完整或没有净含量时为空；配方里没录的水等成分按不要钱算。
     */
    public record Result(List<BigDecimal> amounts, List<BigDecimal> sharePct, BigDecimal rawCost, BigDecimal rawPerKg, boolean complete) {
    }

    /**
     * 按含量（占净含量的百分比）换算每件用量。
     *
     * @return 物料单位不是质量单位时为空；换算后不足最小精度时为 0，由调用方提示
     */
    public static BigDecimal qtyFromPct(BigDecimal pct, BigDecimal netGrams, String unit) {
        BigDecimal gramsPerUnit = FormulaCompliance.toGrams(BigDecimal.ONE, unit);
        if (pct == null || netGrams == null || netGrams.signum() <= 0 || gramsPerUnit == null) {
            return null;
        }
        return pct.multiply(netGrams).divide(HUNDRED.multiply(gramsPerUnit), QTY_SCALE, RoundingMode.HALF_UP);
    }

    /** @param netGrams 每件净含量（g），用来折算每公斤料体成本，可为空 */
    public static Result calculate(List<Line> lines, BigDecimal netGrams) {
        List<BigDecimal> exact = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        boolean complete = !lines.isEmpty();
        for (Line l : lines) {
            BigDecimal amount = l.qtyPer() == null || l.unitPrice() == null ? null : l.qtyPer().multiply(l.unitPrice());
            exact.add(amount);
            if (amount == null) {
                complete = false;
            } else {
                sum = sum.add(amount);
            }
        }
        List<BigDecimal> amounts = new ArrayList<>();
        List<BigDecimal> shares = new ArrayList<>();
        for (BigDecimal a : exact) {
            amounts.add(a == null ? null : a.setScale(MONEY_SCALE, RoundingMode.HALF_UP));
            shares.add(a == null || sum.signum() == 0 ? null : a.multiply(HUNDRED).divide(sum, 1, RoundingMode.HALF_UP));
        }
        BigDecimal perKg = complete && netGrams != null && netGrams.signum() > 0
                ? sum.multiply(BigDecimal.valueOf(1000)).divide(netGrams, 2, RoundingMode.HALF_UP) : null;
        return new Result(amounts, shares, sum.setScale(MONEY_SCALE, RoundingMode.HALF_UP), perKg, complete);
    }

    /** 综合成本测算结果：在原料成本基础上叠加损耗、包材和加工费，并可选计算毛利率。 */
    public record Comprehensive(BigDecimal lossCost, BigDecimal packagingCost, BigDecimal processingFee,
                                BigDecimal totalUnitCost, BigDecimal grossMarginPct) {
    }

    public static Comprehensive comprehensive(BigDecimal rawCost, boolean complete, BigDecimal lossPct,
                                              BigDecimal packagingCost, BigDecimal processingFee, BigDecimal targetPrice) {
        BigDecimal loss = BigDecimal.ZERO;
        if (rawCost != null && lossPct != null && lossPct.signum() > 0) {
            loss = rawCost.multiply(lossPct).divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal pkg = packagingCost == null ? BigDecimal.ZERO : packagingCost.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal proc = processingFee == null ? BigDecimal.ZERO : processingFee.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal total = complete && rawCost != null
                ? rawCost.add(loss).add(pkg).add(proc).setScale(MONEY_SCALE, RoundingMode.HALF_UP) : null;
        BigDecimal margin = (total != null && targetPrice != null && targetPrice.signum() > 0)
                ? targetPrice.subtract(total).multiply(HUNDRED).divide(targetPrice, 1, RoundingMode.HALF_UP) : null;
        return new Comprehensive(loss, pkg, proc, total, margin);
    }
}
