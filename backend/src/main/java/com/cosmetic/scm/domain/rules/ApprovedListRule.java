package com.cosmetic.scm.domain.rules;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import com.cosmetic.scm.domain.AuditResult;

/** 供应商、受托厂的合格名录由哪一次审核决定。 */
public final class ApprovedListRule {

    private ApprovedListRule() {
    }

    /**
     * 取审核日期最近的一次有效结论。“有条件合格”默认不算数，往前找最近的合格或不合格；设置成可以下单以后和合格一样算。
     *
     * @param newestFirst 这家单位的审核，新的在前
     * @return 没有能决定名录的审核时为空
     */
    public static <T> Optional<T> deciding(List<T> newestFirst, Function<T, AuditResult> result, boolean conditionalQualifies) {
        return newestFirst.stream().filter(a -> conditionalQualifies || result.apply(a) != AuditResult.CONDITIONAL).findFirst();
    }
}
