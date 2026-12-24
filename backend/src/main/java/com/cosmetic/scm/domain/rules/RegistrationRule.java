package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.util.Set;

/**
 * 成品的注册、备案情况对生产和上市的限制。《化妆品监督管理条例》第十七条：特殊化妆品经注册后方可生产；
 * 国产普通化妆品应当在上市销售前备案。所以特殊化妆品没拿到注册证（或注册证过期）不能生产，普通化妆品没备案只提醒，上市放行时才拦。
 * 不依赖框架，有单元测试。
 */
public final class RegistrationRule {

    private RegistrationRule() {
    }

    /** 最近一次完成的注册或备案。 */
    public record Filed(boolean special, String filingNo, LocalDate expiry) {
    }

    public enum State {
        OK(false),
        /** 没有完成的注册或备案，也没有在办的特殊化妆品注册。 */
        NOT_FILED(false),
        /** 首次注册还没完成的特殊化妆品。 */
        SPECIAL_PENDING(true),
        /** 注册证过期。 */
        SPECIAL_EXPIRED(true),
        /** 注册、备案已经注销，没有在办新的。 */
        CANCELLED(true);

        private final boolean blocksProduction;

        State(boolean blocksProduction) {
            this.blocksProduction = blocksProduction;
        }

        public boolean blocksProduction() {
            return blocksProduction;
        }
    }

    /**
     * filed 为空表示没有现行的；cancelled：完成过但已经注销；openGeneral：有没完成的普通化妆品备案登记；openSpecial：有没完成、没撤回的特殊化妆品注册登记。
     * 已经备案的普通化妆品再申请特殊化妆品注册时，现在的配方还按备案生产，不受影响。注册证到期当天还有效。
     */
    public static State state(Filed filed, boolean openSpecial, boolean openGeneral, boolean cancelled, LocalDate today) {
        if (filed == null) {
            if (openSpecial) {
                return State.SPECIAL_PENDING;
            }
            // 注销以后重新备案的普通化妆品，和还没备案的一样：上市放行前办完
            return cancelled && !openGeneral ? State.CANCELLED : State.NOT_FILED;
        }
        return filed.special() && filed.expiry() != null && filed.expiry().isBefore(today) ? State.SPECIAL_EXPIRED : State.OK;
    }

    /** 实际生产方在不在注册备案填报的生产企业里。 */
    public enum Coverage {
        COVERED,
        /** 现行的注册备案没有登记生产企业，判断不了。 */
        UNKNOWN,
        NOT_COVERED
    }

    public static Coverage coverage(Set<Long> factoryIds, Long factoryId) {
        if (factoryIds == null || factoryIds.isEmpty()) {
            return Coverage.UNKNOWN;
        }
        return factoryIds.contains(factoryId) ? Coverage.COVERED : Coverage.NOT_COVERED;
    }
}
