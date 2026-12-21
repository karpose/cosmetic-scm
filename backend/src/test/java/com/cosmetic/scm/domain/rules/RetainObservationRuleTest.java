package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.cosmetic.scm.domain.RetainObservationResult;
import com.cosmetic.scm.domain.rules.RetainObservationRule.State;

class RetainObservationRuleTest {

    private static final LocalDate RETAINED = LocalDate.of(2026, 1, 15);
    private static final LocalDate EXP = LocalDate.of(2027, 3, 1);

    @Test
    void nextDueStartsFromTheRetainDateThenTheLastObservation() {
        assertThat(RetainObservationRule.nextDue(RETAINED, null, EXP, 6)).isEqualTo(LocalDate.of(2026, 7, 15));
        assertThat(RetainObservationRule.nextDue(RETAINED, LocalDate.of(2026, 7, 10), EXP, 6)).isEqualTo(LocalDate.of(2027, 1, 10));
        // 补录了留样日以前的观察（不该有，但不能让下次观察日倒退）
        assertThat(RetainObservationRule.nextDue(RETAINED, LocalDate.of(2026, 1, 1), EXP, 6)).isEqualTo(LocalDate.of(2026, 7, 15));
        // 月末：plusMonths 取当月最后一天
        assertThat(RetainObservationRule.nextDue(LocalDate.of(2026, 8, 31), null, null, 6)).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThatThrownBy(() -> RetainObservationRule.nextDue(RETAINED, null, EXP, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lastObservationFallsOnTheExpiryDateThenStops() {
        // 下一次按周期会过了使用期限：限期使用日期那天再看一次
        assertThat(RetainObservationRule.nextDue(RETAINED, LocalDate.of(2027, 1, 10), EXP, 6)).isEqualTo(EXP);
        assertThat(RetainObservationRule.complete(RETAINED, EXP.minusDays(1), EXP)).isFalse();
        assertThat(RetainObservationRule.complete(RETAINED, EXP, EXP)).isTrue();
        assertThat(RetainObservationRule.nextDue(RETAINED, EXP, EXP, 6)).isNull();
        assertThat(RetainObservationRule.state(RETAINED, EXP.plusDays(3), EXP, 6, EXP.plusMonths(5))).isEqualTo(State.COMPLETE);
        // 没有限期使用日期的一直要观察
        assertThat(RetainObservationRule.complete(RETAINED, LocalDate.of(2030, 1, 1), null)).isFalse();
        // 留样时就已过使用期限（期初导入的过期批次）：不要求观察
        LocalDate expired = LocalDate.of(2025, 12, 31);
        assertThat(RetainObservationRule.nextDue(RETAINED, null, expired, 6)).isNull();
        assertThat(RetainObservationRule.state(RETAINED, null, expired, 6, RETAINED)).isEqualTo(State.COMPLETE);
        // 留样日正好是限期使用日期：当天要看一次
        assertThat(RetainObservationRule.state(EXP, null, EXP, 6, EXP)).isEqualTo(State.DUE);
        // 到了限期使用日期没观察：一直逾期，补看一次才不再要求
        assertThat(RetainObservationRule.state(RETAINED, LocalDate.of(2027, 1, 10), EXP, 6, EXP.plusMonths(3))).isEqualTo(State.OVERDUE);
    }

    @Test
    void states() {
        LocalDate due = LocalDate.of(2026, 7, 15);
        assertThat(RetainObservationRule.state(RETAINED, null, EXP, 6, due.minusDays(1))).isEqualTo(State.OK);
        assertThat(RetainObservationRule.state(RETAINED, null, EXP, 6, due)).isEqualTo(State.DUE);
        assertThat(RetainObservationRule.state(RETAINED, null, EXP, 6, due.plusDays(1))).isEqualTo(State.OVERDUE);
        assertThat(State.OVERDUE.problem()).isTrue();
        assertThat(State.DUE.problem()).isFalse();
    }

    @Test
    void onlyAbnormalWithinShelfLifeNeedsADeviation() {
        assertThat(RetainObservationRule.withinShelfLife(EXP, EXP)).isTrue();
        assertThat(RetainObservationRule.withinShelfLife(EXP.plusDays(1), EXP)).isFalse();
        assertThat(RetainObservationRule.withinShelfLife(EXP.plusYears(5), null)).isTrue();
        assertThat(RetainObservationRule.deviationNeeded(RetainObservationResult.ABNORMAL, EXP, EXP)).isTrue();
        assertThat(RetainObservationRule.deviationNeeded(RetainObservationResult.ABNORMAL, EXP.plusDays(1), EXP)).isFalse();
        assertThat(RetainObservationRule.deviationNeeded(RetainObservationResult.NORMAL, EXP, EXP)).isFalse();
    }
}
