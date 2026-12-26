package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import com.cosmetic.scm.domain.rules.CalibrationRule.Record;

import org.junit.jupiter.api.Test;

class CalibrationRuleTest {

    private static final LocalDate D = LocalDate.of(2026, 6, 1);

    @Test
    void dueDateIsNoLaterThanTheCycle() {
        assertThat(CalibrationRule.dueProblem(D, 12, null)).isEmpty();
        assertThat(CalibrationRule.dueProblem(D, 12, D.plusMonths(12))).isEmpty();
        assertThat(CalibrationRule.dueProblem(D, 12, D.plusMonths(12).plusDays(1))).get().asString().contains("2027-06-01");
        assertThat(CalibrationRule.dueProblem(D, 12, D)).get().asString().contains("晚于本次");
    }

    @Test
    void latestGoesByDateThenByEntryOrder() {
        List<Record> all = List.of(new Record(1, D, true), new Record(2, D.minusMonths(6), true), new Record(3, D, false));
        assertThat(CalibrationRule.latest(all)).get().extracting(Record::id).isEqualTo(3L);
        assertThat(CalibrationRule.latest(List.of())).isEmpty();
    }

    @Test
    void failureCoversTheTimeBetweenTheNeighbouringPasses() {
        Record failed = new Record(4, D, false);
        List<Record> all = List.of(new Record(1, D.minusMonths(12), true), new Record(2, D.minusMonths(6), true), new Record(3, D.plusMonths(1), true), failed);
        var range = CalibrationRule.affected(all, failed);
        assertThat(range.from()).isEqualTo(D.minusMonths(6));
        assertThat(range.to()).isEqualTo(D.plusMonths(1));
        assertThat(range.covers(D.minusMonths(6))).isTrue();
        assertThat(range.covers(D.minusMonths(6).minusDays(1))).isFalse();
        assertThat(range.covers(D.plusMonths(1).plusDays(1))).isFalse();
        // 从来没合格过：以前用过的都要看
        assertThat(CalibrationRule.affected(List.of(failed), failed).covers(D.minusYears(5))).isTrue();
    }
}
