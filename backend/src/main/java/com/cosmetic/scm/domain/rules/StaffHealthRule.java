package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

/**
 * 从业人员健康检查（GMP 第十一条）：直接从事化妆品生产活动的人员上岗前检查，上岗后每年检查。
 * 有效期最长 1 年，健康证明上写的有效期更短的按证明；有效期最后一天还算有效。
 */
public final class StaffHealthRule {

    /** 到期前多少天开始提醒。 */
    public static final int WARN_DAYS = 30;

    public enum State {
        NOT_REQUIRED("不要求"), MISSING("没有检查记录"), UNFIT("结论为不宜"), EXPIRED("已过期"), DUE_SOON("快到期"), OK("有效");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        /** 不满足直接从事生产活动的条件。 */
        public boolean problem() {
            return this == MISSING || this == UNFIT || this == EXPIRED;
        }
    }

    private StaffHealthRule() {
    }

    /** 有效期最晚到哪天。 */
    public static LocalDate latestValidUntil(LocalDate checkedOn) {
        return checkedOn.plusYears(1);
    }

    /** validUntil、fit 取最近一次有效的检查，没有检查过的传 null。 */
    public static State state(boolean required, LocalDate validUntil, Boolean fit, LocalDate day) {
        if (!required) {
            return State.NOT_REQUIRED;
        }
        if (validUntil == null) {
            return State.MISSING;
        }
        if (!Boolean.TRUE.equals(fit)) {
            return State.UNFIT;
        }
        if (day.isAfter(validUntil)) {
            return State.EXPIRED;
        }
        return day.isBefore(validUntil.minusDays(WARN_DAYS)) ? State.OK : State.DUE_SOON;
    }
}
