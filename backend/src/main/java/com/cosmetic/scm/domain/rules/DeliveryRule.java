package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** 生产方交付是否准时：按成品入库那天和计划日比，晚 3 天以内算准时。看板、总览和受托厂评分共用。 */
public final class DeliveryRule {

    public static final int GRACE_DAYS = 3;
    /** 承诺的交期还有几天以内，邮件提醒受托厂。 */
    public static final int DUE_WARN_DAYS = 3;

    private DeliveryRule() {
    }

    /** 没完工的委托单，受托厂承诺的交期怎么样。 */
    public enum PromiseState {
        /** 还没承诺 */
        MISSING,
        /** 承诺的日子已经过了 */
        PASSED,
        /** 还没到，但比计划日晚 */
        LATE,
        OK
    }

    /** 比计划日晚了几天，没晚或没有计划日的返回 0。 */
    public static long daysLate(LocalDate planned, LocalDate actual) {
        return planned == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(planned, actual));
    }

    public static boolean onTime(LocalDate planned, LocalDate actual) {
        return daysLate(planned, actual) <= GRACE_DAYS;
    }

    /** 第一次承诺就晚于计划，或者比上次承诺的晚，要写原因；提前的不用。 */
    public static boolean needsDelayReason(LocalDate planned, LocalDate current, LocalDate next) {
        LocalDate base = current == null ? planned : current;
        return base != null && next.isAfter(base);
    }

    public static PromiseState promise(LocalDate planned, LocalDate promised, LocalDate today) {
        if (promised == null) {
            return PromiseState.MISSING;
        }
        if (promised.isBefore(today)) {
            return PromiseState.PASSED;
        }
        return daysLate(planned, promised) > 0 ? PromiseState.LATE : PromiseState.OK;
    }
}
