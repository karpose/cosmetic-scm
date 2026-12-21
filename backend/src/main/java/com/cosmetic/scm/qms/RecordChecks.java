package com.cosmetic.scm.qms;

import java.time.LocalDate;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 总览和自查共用。按业务日期截至指定日，同日多次演练以最后登记的有效记录为准。 */
@Component
@RequiredArgsConstructor
public class RecordChecks {
    private final AccessReviewRepository reviews;
    private final BackupDrillRepository drills;

    @Value("${scm.records.access-review-interval-months:6}")
    private int reviewMonths;
    @Value("${scm.records.backup-drill-interval-months:12}")
    private int drillMonths;

    public record Check(boolean ok, String detail) {}
    public record Result(Check review, Check drill) {}

    public Result asOf(LocalDate day) {
        Check review = check("有效账号权限复核", reviews.latestReview(day), reviewMonths, day);
        Check drill = check("成功的备份恢复演练", drills.latestSuccess(day), drillMonths, day);
        var last = drills.findFirstByVoidedAtIsNullAndRecordDateLessThanEqualOrderByRecordDateDescIdDesc(day);
        if (last.isPresent() && !last.get().isSuccessful()) {
            drill = new Check(false, drill.detail() + "最近一次演练（" + last.get().getRecordDate() + "）失败，请重新演练。");
        }
        return new Result(review, drill);
    }

    private static Check check(String name, LocalDate date, int months, LocalDate day) {
        String label = name + "（周期 " + months + " 个月）";
        if (date == null) return new Check(false, "尚无" + label + "。");
        LocalDate due = date.plusMonths(months);
        boolean ok = !day.isAfter(due);
        return new Check(ok, "最近一次" + label + "为 " + date + "，" + (ok ? "周期内" : "已超期") + "，到期日 " + due + "。");
    }
}
