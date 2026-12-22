package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

/**
 * 普通化妆品年度报告的提交时间：每年 1 月 1 日至 3 月 31 日，提交备案时间满一年的普通化妆品
 * （《化妆品注册备案管理办法》第三十七条、国家药监局 2021 年第 35 号公告）。
 */
public final class AnnualReportRule {

    private AnnualReportRule() {
    }

    public static LocalDate opens(int year) {
        return LocalDate.of(year, 1, 1);
    }

    public static LocalDate deadline(int year) {
        return LocalDate.of(year, 3, 31);
    }

    /** 到这一年的截止日备案满一年的，这一年要报。 */
    public static boolean required(LocalDate filedOn, int year) {
        return !filedOn.plusYears(1).isAfter(deadline(year));
    }

    /**
     * 只知道备案编号里的年份时：前年或更早的一定满一年，今年的一定没满；去年的要看具体日期，
     * 年份认不出或比今年还晚（多半是录错）的也判断不了，返回 null。
     */
    public static Boolean requiredByNumber(Integer numberYear, int year) {
        if (numberYear == null || numberYear > year || numberYear == year - 1) {
            return null;
        }
        return numberYear < year;
    }
}
