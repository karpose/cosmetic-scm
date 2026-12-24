package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** 生产方交付是否准时：按成品入库那天和计划日比，晚 3 天以内算准时。看板和总览共用。 */
public final class DeliveryRule {

    public static final int GRACE_DAYS = 3;

    private DeliveryRule() {
    }

    /** 比计划日晚了几天，没晚或没有计划日的返回 0。 */
    public static long daysLate(LocalDate planned, LocalDate actual) {
        return planned == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(planned, actual));
    }

    public static boolean onTime(LocalDate planned, LocalDate actual) {
        return daysLate(planned, actual) <= GRACE_DAYS;
    }
}
