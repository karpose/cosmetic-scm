package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

import com.cosmetic.scm.domain.RetainObservationResult;

/**
 * 留样定期观察（《化妆品生产质量管理规范》第十八条、第五十六条；检查要点委托生产版第 16 项第 3、4 点）：
 * 委托方按留样管理制度对留样定期观察，记录留样在使用期限内的质量情况；使用期限内发现变质的，及时分析原因，依法召回已上市的这批产品。
 * <p>
 * 观察周期由企业的留样管理制度定（{@code scm.retain.observe-interval-months}，系统默认 6 个月）。
 * 下次观察日 = 上次观察日（没有观察过的按留样日）+ 周期，但不晚于限期使用日期：使用期限届满那天要再看一次，
 * 这样整个使用期限都有记录。观察日不早于限期使用日期的那次观察之后就不再要求（留样还要保存 6 个月，但过了使用期限的质量情况不用再记录）；
 * 留样时就已过使用期限的（期初导入的过期批次）也不要求。
 * 使用期限内（观察日不晚于限期使用日期）观察异常的要生成偏差分析原因；过了使用期限的异常只记录。没有限期使用日期的批次按一直在使用期限内算。
 * 不依赖框架，有单元测试。
 */
public final class RetainObservationRule {

    public enum State {
        /** 下次观察日还没到。 */
        OK("按期", false),
        /** 今天就是下次观察日。 */
        DUE("今天要观察", false),
        /** 下次观察日已过还没观察。 */
        OVERDUE("观察逾期", true),
        /** 使用期限届满后已经观察过，或者留样时就已过使用期限（期初导入的过期批次），不再要求观察。 */
        COMPLETE("已到使用期限，不再要求", false);

        private final String label;
        private final boolean problem;

        State(String label, boolean problem) {
            this.label = label;
            this.problem = problem;
        }

        public String getLabel() {
            return label;
        }

        public boolean problem() {
            return problem;
        }
    }

    private RetainObservationRule() {
    }

    /** 不再要求观察：最近一次观察不早于限期使用日期，或者留样日已晚于限期使用日期。 */
    public static boolean complete(LocalDate retainedOn, LocalDate lastObserved, LocalDate expDate) {
        return expDate != null && ((lastObserved != null && !lastObserved.isBefore(expDate)) || (retainedOn != null && retainedOn.isAfter(expDate)));
    }

    /** 下次观察日；不再要求观察的返回 null。 */
    public static LocalDate nextDue(LocalDate retainedOn, LocalDate lastObserved, LocalDate expDate, int intervalMonths) {
        if (intervalMonths < 1) {
            throw new IllegalArgumentException("观察周期至少 1 个月");
        }
        if (complete(retainedOn, lastObserved, expDate)) {
            return null;
        }
        LocalDate base = lastObserved != null && (retainedOn == null || lastObserved.isAfter(retainedOn)) ? lastObserved : retainedOn;
        LocalDate due = base.plusMonths(intervalMonths);
        return expDate != null && expDate.isBefore(due) ? expDate : due;
    }

    /** asOf 这天的观察状态。 */
    public static State state(LocalDate retainedOn, LocalDate lastObserved, LocalDate expDate, int intervalMonths, LocalDate asOf) {
        LocalDate due = nextDue(retainedOn, lastObserved, expDate, intervalMonths);
        if (due == null) {
            return State.COMPLETE;
        }
        int c = asOf.compareTo(due);
        return c < 0 ? State.OK : c == 0 ? State.DUE : State.OVERDUE;
    }

    /** 观察日在使用期限内（不晚于限期使用日期）。 */
    public static boolean withinShelfLife(LocalDate observedOn, LocalDate expDate) {
        return expDate == null || !observedOn.isAfter(expDate);
    }

    /** 要生成偏差分析原因：使用期限内观察异常。 */
    public static boolean deviationNeeded(RetainObservationResult result, LocalDate observedOn, LocalDate expDate) {
        return result == RetainObservationResult.ABNORMAL && withinShelfLife(observedOn, expDate);
    }
}
