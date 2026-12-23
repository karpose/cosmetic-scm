package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;

import com.cosmetic.scm.domain.Severity;

/**
 * 不良反应的法定期限（国家药监局 2022 年第 16 号公告《化妆品不良反应监测管理办法》，2022-10-01 起施行），都从发现或者获知之日起算：
 * 第二十三条向监测机构报告，一般 30 日、严重 15 日、可能引发较大社会影响 3 日；
 * 第二十六条完成分析评价并报送自查报告，严重 20 日、可能引发较大社会影响 10 日，一般的不要求自查报告。
 */
public final class AdverseReportRule {
    private AdverseReportRule() {}

    public static LocalDate deadline(LocalDate received, Severity severity) {
        return received.plusDays(switch (severity) {
            case NORMAL -> 30;
            case SERIOUS -> 15;
            case SOCIAL -> 3;
        });
    }

    /** 自查报告的报送截止日，不要求的返回 null。 */
    public static LocalDate analysisDeadline(LocalDate received, Severity severity) {
        return switch (severity) {
            case NORMAL -> null;
            case SERIOUS -> received.plusDays(20);
            case SOCIAL -> received.plusDays(10);
        };
    }
}
