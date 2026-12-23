package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 每件成品的配方成本：原料和包材分开算，加上损耗和加工费；原料另按每公斤料体折算。
 * 有行缺单价或用量时照样把能算的加起来，complete 为 false，不能当成完整的成本。纯函数。
 */
public final class FormulaCost {

    /** 配方单耗存 6 位小数，按含量换算时按同样的精度，和保存后的配方一致。 */
    public static final int QTY_SCALE = 6;

    private static final int MONEY_SCALE = 4;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private FormulaCost() {
    }

    /** qtyPer 每件用量，unitPrice 元 / 物料单位，任一为空表示这一行算不出来。 */
    public record Line(boolean rawMaterial, BigDecimal qtyPer, BigDecimal unitPrice) {
    }

    /**
     * amounts、sharePct 和输入逐行对应，算不出的行为空；sharePct 是占已算出物料成本的百分比。
     * rawPerKg：原料成本按净含量折算到每公斤料体，有原料缺价或没有净含量时为空；配方里没录的水等成分按不要钱算。
     */
    public record Result(List<BigDecimal> amounts, List<BigDecimal> sharePct, BigDecimal rawCost, BigDecimal packCost,
                         BigDecimal materialCost, BigDecimal lossCost, BigDecimal processingFee, BigDecimal totalCost,
                         BigDecimal rawPerKg, boolean complete) {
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

    /**
     * @param netGrams      每件净含量（g），用来折算每公斤料体成本，可为空
     * @param lossPct       损耗率 %，按物料成本加成，为空按 0
     * @param processingFee 每件加工费，为空按 0
     */
    public static Result calculate(List<Line> lines, BigDecimal netGrams, BigDecimal lossPct, BigDecimal processingFee) {
        List<BigDecimal> exact = new ArrayList<>();
        BigDecimal raw = BigDecimal.ZERO;
        BigDecimal pack = BigDecimal.ZERO;
        boolean complete = !lines.isEmpty();
        boolean hasRaw = false;
        boolean rawMissing = false;
        for (Line l : lines) {
            BigDecimal amount = l.qtyPer() == null || l.unitPrice() == null ? null : l.qtyPer().multiply(l.unitPrice());
            exact.add(amount);
            if (l.rawMaterial()) {
                hasRaw = true;
                rawMissing |= amount == null;
            }
            if (amount == null) {
                complete = false;
            } else if (l.rawMaterial()) {
                raw = raw.add(amount);
            } else {
                pack = pack.add(amount);
            }
        }
        BigDecimal sum = raw.add(pack);
        List<BigDecimal> amounts = new ArrayList<>();
        List<BigDecimal> shares = new ArrayList<>();
        for (BigDecimal a : exact) {
            amounts.add(a == null ? null : money(a));
            shares.add(a == null || sum.signum() == 0 ? null : a.multiply(HUNDRED).divide(sum, 1, RoundingMode.HALF_UP));
        }
        BigDecimal material = money(sum);
        BigDecimal loss = lossPct == null ? money(BigDecimal.ZERO) : money(sum.multiply(lossPct).divide(HUNDRED));
        BigDecimal fee = processingFee == null ? money(BigDecimal.ZERO) : money(processingFee);
        BigDecimal perKg = hasRaw && !rawMissing && netGrams != null && netGrams.signum() > 0
                ? raw.multiply(BigDecimal.valueOf(1000)).divide(netGrams, 2, RoundingMode.HALF_UP) : null;
        return new Result(amounts, shares, money(raw), money(pack), material, loss, fee, material.add(loss).add(fee), perKg, complete);
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
