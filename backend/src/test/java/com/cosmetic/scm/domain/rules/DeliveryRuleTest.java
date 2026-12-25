package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.cosmetic.scm.domain.rules.DeliveryRule.PromiseState;
import com.cosmetic.scm.domain.rules.SupplierScore.AuditLevel;

import org.junit.jupiter.api.Test;

class DeliveryRuleTest {

    private static final LocalDate D = LocalDate.of(2026, 12, 10);

    @Test
    void threeDaysLateIsStillOnTime() {
        assertThat(DeliveryRule.onTime(D, D.plusDays(3))).isTrue();
        assertThat(DeliveryRule.onTime(D, D.plusDays(4))).isFalse();
        assertThat(DeliveryRule.daysLate(D, D.minusDays(5))).isZero();
    }

    @Test
    void aReasonIsNeededOnlyWhenTheDateMovesLater() {
        assertThat(DeliveryRule.needsDelayReason(D, null, D)).isFalse();
        assertThat(DeliveryRule.needsDelayReason(D, null, D.plusDays(1))).as("第一次就晚于计划").isTrue();
        assertThat(DeliveryRule.needsDelayReason(D, D.plusDays(5), D.plusDays(5))).isFalse();
        assertThat(DeliveryRule.needsDelayReason(D, D.plusDays(5), D.plusDays(2))).as("比上次早，虽然还晚于计划").isFalse();
        assertThat(DeliveryRule.needsDelayReason(D, D.minusDays(5), D.minusDays(4))).as("比上次晚，虽然还早于计划").isTrue();
        assertThat(DeliveryRule.needsDelayReason(null, null, D)).isFalse();
    }

    @Test
    void promiseStates() {
        assertThat(DeliveryRule.promise(D, null, D)).isEqualTo(PromiseState.MISSING);
        assertThat(DeliveryRule.promise(D, D.minusDays(1), D)).isEqualTo(PromiseState.PASSED);
        assertThat(DeliveryRule.promise(D, D, D)).as("当天还没过").isEqualTo(PromiseState.OK);
        assertThat(DeliveryRule.promise(D, D.plusDays(1), D)).isEqualTo(PromiseState.LATE);
    }

    @Test
    void factoryScoreUsesFourPartsAndSkipsMissingOnes() {
        // 合格 9/10 × 40 = 36，准时 3/4 × 30 = 22.5，用料 1/2 × 10 = 5，审核 20，合计 83.5
        assertThat(FactoryScore.of(10, 1, 4, 3, 2, 1, AuditLevel.PASS)).isEqualTo(new SupplierScore.Result(84, "B"));
        assertThat(FactoryScore.of(0, 0, 0, 0, 0, 0, AuditLevel.CONDITIONAL)).isEqualTo(new SupplierScore.Result(60, "C"));
        assertThat(FactoryScore.of(1, 1, 1, 0, 1, 1, AuditLevel.FAIL)).isEqualTo(new SupplierScore.Result(0, "D"));
        assertThat(FactoryScore.of(0, 0, 0, 0, 0, 0, null)).isNull();
        assertThat(FactoryScore.overused(new BigDecimal("5.0"))).isFalse();
        assertThat(FactoryScore.overused(new BigDecimal("5.1"))).isTrue();
        assertThat(FactoryScore.overused(null)).isFalse();
    }
}
