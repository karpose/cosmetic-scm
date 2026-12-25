package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class ConsignmentRuleTest {

    private static final LocalDate JAN = LocalDate.of(2026, 1, 31);
    private static final LocalDate MAR = LocalDate.of(2026, 3, 10);

    @Test
    void freeIsWhatNoOpenOrderHolds() {
        assertThat(ConsignmentRule.free(new BigDecimal("10"), new BigDecimal("7.5"))).isEqualByComparingTo("2.5");
        assertThat(ConsignmentRule.free(new BigDecimal("10"), BigDecimal.ZERO)).isEqualByComparingTo("10");
        // 以前在库存作业里扣过，账面比占用少：没有余料，不出现负数
        assertThat(ConsignmentRule.free(new BigDecimal("5"), new BigDecimal("7"))).isEqualByComparingTo("0");
    }

    @Test
    void nextCountRunsFromTheLastCountOrTheFirstArrival() {
        assertThat(ConsignmentRule.nextCount(null, null, 3)).isNull();
        assertThat(ConsignmentRule.nextCount(null, MAR, 3)).isEqualTo("2026-06-10");
        assertThat(ConsignmentRule.nextCount(MAR, JAN, 3)).isEqualTo("2026-06-10");
        // 上次对完账以后料清空过，现在的料是后来到的：从新料到厂那天算
        assertThat(ConsignmentRule.nextCount(JAN, MAR, 3)).isEqualTo("2026-06-10");
        // 月底顺延到当月最后一天
        assertThat(ConsignmentRule.nextCount(JAN, null, 3)).isEqualTo("2026-04-30");
    }
}
