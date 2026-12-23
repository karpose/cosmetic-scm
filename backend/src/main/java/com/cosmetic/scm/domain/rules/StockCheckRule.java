package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

import com.cosmetic.scm.domain.StockCheckResult;

/**
 * 在库产品定期检查（《化妆品生产质量管理规范》第五十九条；检查要点委托生产版第 20 项第 3 点）。
 * 下次检查日 = 上次检查日（没有检查过的按在库成品里最早的入账日）+ 周期。周期由企业定，法规只写“定期”。
 * 有效期当天还能用，第二天起算超过使用期限。不依赖框架，有单元测试。
 */
public final class StockCheckRule {

    private StockCheckRule() {
    }

    /** 下次检查日；仓库里没有成品（earliestIn 为空）的不要求，返回 null。 */
    public static LocalDate nextDue(LocalDate lastChecked, LocalDate earliestIn, int intervalMonths) {
        if (intervalMonths < 1) {
            throw new IllegalArgumentException("检查周期至少 1 个月");
        }
        if (earliestIn == null) {
            return null;
        }
        return (lastChecked == null ? earliestIn : lastChecked).plusMonths(intervalMonths);
    }

    /** 下次检查日当天就要做，之后算逾期。 */
    public static boolean due(LocalDate nextDue, LocalDate asOf) {
        return nextDue != null && !asOf.isBefore(nextDue);
    }

    public static boolean expired(LocalDate expDate, LocalDate checkedOn) {
        return expDate != null && checkedOn.isAfter(expDate);
    }

    /** 过期的不管人工怎么填都按超过使用期限算。 */
    public static StockCheckResult judge(boolean abnormal, LocalDate expDate, LocalDate checkedOn) {
        if (expired(expDate, checkedOn)) {
            return StockCheckResult.EXPIRED;
        }
        return abnormal ? StockCheckResult.ABNORMAL : StockCheckResult.NORMAL;
    }
}
