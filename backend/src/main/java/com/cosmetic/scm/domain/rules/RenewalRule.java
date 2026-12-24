package com.cosmetic.scm.domain.rules;

import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * 特殊化妆品注册证的延续申请期限（《化妆品注册备案管理办法》第四十三条）：有效期届满前 90 个工作日至 30 个工作日期间提出，逾期不再受理。
 * 工作日按周一至周五算，不扣法定节假日，所以实际的截止日可能更早：提前 {@link #BUFFER} 个工作日就按紧急提醒。不依赖框架，有单元测试。
 */
public final class RenewalRule {

    public static final int OPENS = 90;
    public static final int CLOSES = 30;
    /** 期间有春节、国庆等长假时，实际截止日会比算出来的早几天。 */
    public static final int BUFFER = 10;

    private RenewalRule() {
    }

    public enum State {
        /** 还没到能申请的时候 */
        EARLY,
        OPEN,
        /** 快截止了 */
        URGENT,
        /** 过了申请期限，注册证还没到期 */
        MISSED,
        EXPIRED
    }

    public record Window(LocalDate opensOn, LocalDate closesOn) {
    }

    public static Window window(LocalDate expiry) {
        return new Window(minusWorkdays(expiry, OPENS), minusWorkdays(expiry, CLOSES));
    }

    public static State state(LocalDate expiry, LocalDate today) {
        if (today.isAfter(expiry)) {
            return State.EXPIRED;
        }
        Window w = window(expiry);
        if (today.isAfter(w.closesOn())) {
            return State.MISSED;
        }
        if (today.isBefore(w.opensOn())) {
            return State.EARLY;
        }
        return today.isBefore(minusWorkdays(w.closesOn(), BUFFER)) ? State.OPEN : State.URGENT;
    }

    /** date 之前第 n 个工作日。 */
    static LocalDate minusWorkdays(LocalDate date, int n) {
        LocalDate d = date;
        for (int left = n; left > 0; ) {
            d = d.minusDays(1);
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                left--;
            }
        }
        return d;
    }
}
