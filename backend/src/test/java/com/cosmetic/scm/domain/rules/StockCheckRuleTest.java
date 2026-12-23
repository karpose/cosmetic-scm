package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.cosmetic.scm.domain.StockCheckResult;

class StockCheckRuleTest {

    private static final LocalDate D = LocalDate.of(2026, 1, 31);

    @Test
    void nextDueCountsFromLastCheckOrEarliestStock() {
        assertThat(StockCheckRule.nextDue(null, D, 3)).isEqualTo(LocalDate.of(2026, 4, 30));
        assertThat(StockCheckRule.nextDue(LocalDate.of(2026, 3, 1), D, 3)).isEqualTo(LocalDate.of(2026, 6, 1));
        // 没有在库成品的仓库不要求
        assertThat(StockCheckRule.nextDue(D, null, 3)).isNull();
        assertThatThrownBy(() -> StockCheckRule.nextDue(D, D, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dueOnTheDayItself() {
        assertThat(StockCheckRule.due(D, D.minusDays(1))).isFalse();
        assertThat(StockCheckRule.due(D, D)).isTrue();
        assertThat(StockCheckRule.due(null, D)).isFalse();
    }

    @Test
    void expiredWinsOverWhatWasEntered() {
        assertThat(StockCheckRule.judge(false, D, D)).isEqualTo(StockCheckResult.NORMAL);
        assertThat(StockCheckRule.judge(false, D, D.plusDays(1))).isEqualTo(StockCheckResult.EXPIRED);
        assertThat(StockCheckRule.judge(true, D, D.plusDays(1))).isEqualTo(StockCheckResult.EXPIRED);
        assertThat(StockCheckRule.judge(true, null, D)).isEqualTo(StockCheckResult.ABNORMAL);
    }
}
