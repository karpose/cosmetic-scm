package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.util.List;

import com.cosmetic.scm.domain.RaiseFreeMode;

/**
 * 采购改价超过基准价（定标价或协议价）时，要不要另一个人签批。
 * 按整张单改完以后的单价累计，不看这一次改了多少，否则分几次小额抬价就能绕过签批。
 */
public final class PriceRaiseRule {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private PriceRaiseRule() {
    }

    /** 采购单的一行：改完以后的单价和基准价，没有的为 null。 */
    public record Line(BigDecimal qty, BigDecimal unitPrice, BigDecimal referencePrice) {

        private boolean comparable() {
            return unitPrice != null && referencePrice != null;
        }
    }

    /** 比基准价多付的合计。低于基准价的行不抵扣，没有基准价的行不计。 */
    public static BigDecimal excess(List<Line> lines) {
        return lines.stream().filter(l -> l.comparable() && l.unitPrice().compareTo(l.referencePrice()) > 0)
                .map(l -> l.unitPrice().subtract(l.referencePrice()).multiply(l.qty())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** 多付的合计没有超过免签额度。等于额度算没超过。 */
    public static boolean withinFree(List<Line> lines, RaiseFreeMode mode, BigDecimal value) {
        BigDecimal excess = excess(lines);
        return switch (mode) {
            case NONE -> excess.signum() == 0;
            case AMOUNT -> excess.compareTo(value) <= 0;
            case PCT -> {
                BigDecimal base = lines.stream().filter(Line::comparable).map(l -> l.referencePrice().multiply(l.qty()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                yield excess.multiply(HUNDRED).compareTo(base.multiply(value)) <= 0;
            }
        };
    }
}
