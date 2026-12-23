package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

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
        SPECIAL_EXPIRED(true);

        private final boolean blocksProduction;

        State(boolean blocksProduction) {
            this.blocksProduction = blocksProduction;
        }

        public boolean blocksProduction() {
            return blocksProduction;
        }
    }

    /**
     * filed 为空表示从没完成过；openSpecial：有没完成、没撤回的特殊化妆品注册登记。
     * 已经备案的普通化妆品再申请特殊化妆品注册时，现在的配方还按备案生产，不受影响。注册证到期当天还有效。
     */
    public static State state(Filed filed, boolean openSpecial, LocalDate today) {
        if (filed == null) {
            return openSpecial ? State.SPECIAL_PENDING : State.NOT_FILED;
        }
        return filed.special() && filed.expiry() != null && filed.expiry().isBefore(today) ? State.SPECIAL_EXPIRED : State.OK;
    }
}
