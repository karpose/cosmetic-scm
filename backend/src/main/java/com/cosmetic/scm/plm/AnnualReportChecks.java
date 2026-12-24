package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.AnnualReportStatus;
import com.cosmetic.scm.domain.FilingReviewSubject;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.domain.rules.AnnualReportRule;
import com.cosmetic.scm.domain.rules.FilingNumber;
import com.cosmetic.scm.master.Item;

/** 备案资料审核和年度报告的核对，总览、年度报告页和 GMP 自查第 4 项共用，只读仓库。 */
public final class AnnualReportChecks {

    private AnnualReportChecks() {
    }

    public record Due(Long fgItemId, String fgCode, String fgName, String filingNo, LocalDate filedOn) {
    }

    /** due：这一年要报还没登记提交；unknown：备案日期没登记，从备案编号的年份也判断不了满没满一年。 */
    public record Status(List<Due> due, List<Due> unknown) {
    }

    /** 现行的那条是普通化妆品备案。 */
    static boolean isGeneral(List<ProductFiling> filed) {
        return ProductRegistrations.current(filed).filter(AnnualReportChecks::general).isPresent();
    }

    /** 主数据带出来的记录类型一律先记成普通化妆品，还没核对过（没有日期）的看编号是不是特殊化妆品注册证。 */
    private static boolean general(ProductFiling f) {
        return f.getFilingType() == FilingType.GENERAL && !(filedOn(f) == null && FilingNumber.isSpecial(f.getFilingNo()));
    }

    /** 已完成的记录没有日期，而且从编号判断不了，要人工补登：编号年份是去年的、认不出年份的、特殊化妆品（要有效期）。 */
    public static boolean needsDate(ProductFiling f, int year) {
        return f.getStatus() == FilingStatus.FILED && filedOn(f) == null
                && (!general(f) || AnnualReportRule.requiredByNumber(FilingNumber.generalYear(f.getFilingNo()), year) == null);
    }

    public static Status status(ProductFilingRepository filings, AnnualReportRepository reports, Map<Long, Item> items, int year) {
        Map<Long, List<ProductFiling>> byItem = filings.findByStatus(FilingStatus.FILED).stream()
                .sorted(Comparator.comparing(ProductFiling::getId).reversed()).collect(Collectors.groupingBy(ProductFiling::getFgItemId));
        Set<Long> done = reports.findByReportYearAndStatus(year, AnnualReportStatus.SUBMITTED).stream().map(AnnualReport::getFgItemId).collect(Collectors.toSet());
        List<Due> due = new ArrayList<>();
        List<Due> unknown = new ArrayList<>();
        byItem.forEach((fgId, list) -> {
            Item fg = items.get(fgId);
            if (fg == null || !fg.isActive() || fg.getMainItemId() != null || done.contains(fgId) || !isGeneral(list)) {
                return;
            }
            // 满一年从第一次备案算，后来的变更备案不重新起算；有一条判断不了，最早的日期就说不准
            boolean missing = list.stream().anyMatch(f -> needsDate(f, year));
            boolean byNumber = list.stream().filter(AnnualReportChecks::general)
                    .anyMatch(f -> Boolean.TRUE.equals(AnnualReportRule.requiredByNumber(FilingNumber.generalYear(f.getFilingNo()), year)));
            LocalDate first = list.stream().filter(f -> f.getFilingType() == FilingType.GENERAL).map(AnnualReportChecks::filedOn)
                    .filter(java.util.Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            Due d = new Due(fgId, fg.getCode(), fg.getName(), fg.getFilingNo(), first);
            if (byNumber || first != null && AnnualReportRule.required(first, year)) {
                due.add(d);
            } else if (missing) {
                unknown.add(d);
            }
        });
        due.sort(Comparator.comparing(Due::fgCode));
        unknown.sort(Comparator.comparing(Due::fgCode));
        return new Status(due, unknown);
    }

    /** 公告写的是“提交备案时间满一年”，有提交日期的用提交日期。 */
    private static LocalDate filedOn(ProductFiling f) {
        return f.getSubmittedDate() != null ? f.getSubmittedDate() : f.getFiledDate();
    }

    /** 自查期间：提交了备案却没有审核记录的，和截止日落在期间内、没登记提交的年度报告。 */
    public static List<String> problems(ProductFilingRepository filings, AnnualReportRepository reports, FilingReviewRepository reviews,
                                        Map<Long, Item> items, LocalDate from, LocalDate to, LocalDate today) {
        List<String> out = new ArrayList<>();
        List<ProductFiling> submitted = filings.findBySubmittedDateBetweenOrderById(from, to);
        if (!submitted.isEmpty()) {
            Set<Long> passed = reviews.findBySubjectAndSubjectIdIn(FilingReviewSubject.FILING, submitted.stream().map(ProductFiling::getId).toList()).stream()
                    .filter(FilingReview::isPassed).map(FilingReview::getSubjectId).collect(Collectors.toSet());
            submitted.stream().filter(f -> !passed.contains(f.getId())).forEach(f -> out.add(items.get(f.getFgItemId()).getName() + "："
                    + f.getSubmittedDate() + " 提交的" + f.getFilingType().getLabel() + "没有提交前的资料审核记录"));
        }
        for (int year = from.getYear(); year <= to.getYear(); year++) {
            LocalDate deadline = AnnualReportRule.deadline(year);
            if (deadline.isBefore(from) || deadline.isAfter(to) || !today.isAfter(deadline)) {
                continue;
            }
            for (Due d : status(filings, reports, items, year).due()) {
                out.add(d.fgName() + "：" + year + " 年度报告到 " + deadline + " 截止，没有登记提交");
            }
        }
        return out;
    }
}
