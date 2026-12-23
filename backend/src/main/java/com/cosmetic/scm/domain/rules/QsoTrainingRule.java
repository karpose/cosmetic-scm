package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 质量安全负责人每年相关学习培训不少于 40 学时（主体责任规定第二十二条），按自然年累计。 */
public final class QsoTrainingRule {

    public static final BigDecimal REQUIRED_HOURS = new BigDecimal("40");

    /** 当年还没学够的，年底前多少天开始提醒。 */
    public static final int WARN_DAYS = 90;

    private QsoTrainingRule() {
    }

    /** 还差多少学时，够了为 0。 */
    public static BigDecimal shortage(BigDecimal hours) {
        return REQUIRED_HOURS.subtract(hours).max(BigDecimal.ZERO);
    }

    public static boolean remind(BigDecimal hours, LocalDate today) {
        return shortage(hours).signum() > 0 && !today.isBefore(LocalDate.of(today.getYear(), 12, 31).minusDays(WARN_DAYS));
    }

    /** 截至 day 已经结束的最近一个自然年：12 月 31 日当天算结束。 */
    public static int lastFullYear(LocalDate day) {
        return day.getMonthValue() == 12 && day.getDayOfMonth() == 31 ? day.getYear() : day.getYear() - 1;
    }
}
