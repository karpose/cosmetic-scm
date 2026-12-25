package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 受托厂寄存仓里的料：多少还记在没完工的委托单上、多少是可以给下一张单用的余料，以及下次对账日期。 */
public final class ConsignmentRule {

    private ConsignmentRule() {
    }

    /** 余料 = 账面 - 没完工委托单占用；账面比占用少（以前在库存作业里扣过）时没有余料。 */
    public static BigDecimal free(BigDecimal onHand, BigDecimal held) {
        return onHand.subtract(held).max(BigDecimal.ZERO);
    }

    /** 从上次对账日算；没有对过账的，从现有的料最早到厂那天算。两个都没有时为空。 */
    public static LocalDate nextCount(LocalDate lastCount, LocalDate firstArrival, int intervalMonths) {
        LocalDate from = lastCount != null && (firstArrival == null || !lastCount.isBefore(firstArrival)) ? lastCount : firstArrival;
        return from == null ? null : from.plusMonths(intervalMonths);
    }
}
