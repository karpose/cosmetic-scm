package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.domain.MoStage;

/** 自产批生产记录的规则：工艺路线够不够用、生产日期和工序记录对不对得上。 */
public final class BatchRecordRule {

    private BatchRecordRule() {
    }

    /**
     * 这个工序范围的单子能不能用这条工艺路线。bulkSteps 是逐道工序“是不是配制工序”。
     * 没有工艺路线就没有批记录；分段生产的没标清楚，批记录会漏掉或多出工序。
     */
    public static Optional<String> routingProblem(String productName, List<Boolean> bulkSteps, MoStage stage) {
        if (bulkSteps.isEmpty()) {
            return Optional.of(productName + " 没有生效的工艺路线，发料后不会有批生产记录");
        }
        long bulk = bulkSteps.stream().filter(b -> b).count();
        if (stage != MoStage.WHOLE && (bulk == 0 || bulk == bulkSteps.size())) {
            return Optional.of(productName + " 的工艺路线没有分清哪些是配制工序");
        }
        return Optional.empty();
    }

    /** 没填生产日期时用第一道工序的日期：有效期从它算，用入库当天会把有效期算长。 */
    public static LocalDate defaultMfgDate(LocalDate firstStep, LocalDate today) {
        return firstStep == null ? today : firstStep;
    }

    /** 生产日期要落在第一道到最后一道工序之间，否则写说明。firstStep 为空是没有批记录的。 */
    public static Optional<String> mfgDateProblem(LocalDate mfg, LocalDate firstStep, LocalDate lastStep) {
        if (firstStep == null || lastStep == null || !mfg.isBefore(firstStep) && !mfg.isAfter(lastStep)) {
            return Optional.empty();
        }
        return Optional.of("生产日期 " + mfg + " 和批生产记录对不上：第一道工序 " + firstStep + "，最后一道 " + lastStep);
    }
}
