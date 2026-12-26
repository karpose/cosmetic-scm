package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import com.cosmetic.scm.domain.MoStage;

import org.junit.jupiter.api.Test;

class BatchRecordRuleTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 10);

    @Test
    void routingMustExistAndSplitWhenStaged() {
        assertThat(BatchRecordRule.routingProblem("面霜", List.of(), MoStage.WHOLE)).get().asString().contains("没有生效的工艺路线");
        assertThat(BatchRecordRule.routingProblem("面霜", List.of(false, false), MoStage.WHOLE)).isEmpty();
        assertThat(BatchRecordRule.routingProblem("面霜", List.of(false, false), MoStage.BULK)).get().asString().contains("配制工序");
        assertThat(BatchRecordRule.routingProblem("面霜", List.of(true, true), MoStage.BULK)).isPresent();
        assertThat(BatchRecordRule.routingProblem("面霜", List.of(true, false), MoStage.BULK)).isEmpty();
    }

    @Test
    void productionDateLiesBetweenFirstAndLastStep() {
        assertThat(BatchRecordRule.defaultMfgDate(D.minusDays(3), D)).isEqualTo(D.minusDays(3));
        assertThat(BatchRecordRule.defaultMfgDate(null, D)).isEqualTo(D);
        assertThat(BatchRecordRule.mfgDateProblem(D.minusDays(3), D.minusDays(3), D)).isEmpty();
        assertThat(BatchRecordRule.mfgDateProblem(D, D.minusDays(3), D)).isEmpty();
        assertThat(BatchRecordRule.mfgDateProblem(D.plusDays(1), D.minusDays(3), D)).isPresent();
        assertThat(BatchRecordRule.mfgDateProblem(D.minusDays(4), D.minusDays(3), D)).get().asString().contains("2026-12-07");
        assertThat(BatchRecordRule.mfgDateProblem(D, null, null)).isEmpty();
    }
}
