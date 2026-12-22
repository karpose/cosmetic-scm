package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

/**
 * 质量安全负责人定期向法定代表人书面报告质量管理体系运行情况（《化妆品生产质量管理规范》第七条、第五十条；检查要点委托生产版第 4 项第 3 点）。
 * 法规只要求“定期”，没有规定多久一次，周期由企业定（{@code scm.qso.report-interval-months}）。
 * 下次报告的截止日 = 最近一份有效报告的报告日期 + 周期；从没报告过的，从现任任职、在系统里生效两个日期中晚的那个起算。截止日当天不算逾期。
 * 不依赖框架，有单元测试。
 */
public final class QsoReportRule {

    /** 截止日前多少天开始提醒。 */
    public static final int WARN_DAYS = 14;

    public enum State {
        OK, DUE_SOON, OVERDUE
    }

    private QsoReportRule() {
    }

    public static LocalDate due(LocalDate lastReportOn, LocalDate appointedOn, LocalDate activatedOn, int intervalMonths) {
        if (intervalMonths < 1) {
            throw new IllegalArgumentException("报告周期至少 1 个月");
        }
        LocalDate base = lastReportOn;
        if (base == null) {
            base = activatedOn != null && activatedOn.isAfter(appointedOn) ? activatedOn : appointedOn;
        }
        return base.plusMonths(intervalMonths);
    }

    public static State state(LocalDate due, LocalDate day) {
        if (day.isAfter(due)) {
            return State.OVERDUE;
        }
        return day.isBefore(due.minusDays(WARN_DAYS)) ? State.OK : State.DUE_SOON;
    }
}
