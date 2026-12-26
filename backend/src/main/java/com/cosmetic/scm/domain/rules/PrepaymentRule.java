package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 预付款抵扣：对账单里有哪张采购单或委托单的货款，就用那张单付过的预付款抵，先付的先用。 */
public final class PrepaymentRule {

    private PrepaymentRule() {
    }

    /** 一笔还有余额的预付款。order 是它对应的单子。 */
    public record Available(Long id, String order, BigDecimal balance) {
    }

    /**
     * 每笔抵多少，只列大于 0 的。同一张单抵的不超过它在这张对账单里的金额：没收到的货，预付款留给下一张；
     * 合计不超过对账单未付的金额。
     */
    public static Map<Long, BigDecimal> allocate(BigDecimal unpaid, Map<String, BigDecimal> amountByOrder, List<Available> available) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        Map<String, BigDecimal> room = new HashMap<>(amountByOrder);
        BigDecimal left = unpaid;
        for (Available a : available) {
            BigDecimal use = a.balance().min(room.getOrDefault(a.order(), BigDecimal.ZERO)).min(left);
            if (use.signum() > 0) {
                out.put(a.id(), use);
                room.merge(a.order(), use.negate(), BigDecimal::add);
                left = left.subtract(use);
            }
        }
        return out;
    }
}
