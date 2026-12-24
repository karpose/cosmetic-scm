package com.cosmetic.scm.support;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** 测试里的“今天”和“现在”，和系统的 TimeProvider 一样按上海算。CI 是 UTC，北京时间 0 点到 8 点之间直接取 LocalDate.now() 会早一天。 */
public final class BusinessTime {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private BusinessTime() {
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }
}
