package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class OrderLotTest {

    private static BigDecimal n(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    private static OrderLot lot(String min, String multiple) {
        return new OrderLot(n(min), n(multiple));
    }

    @Test
    void raisesToMinimumThenRoundsUpToMultiple() {
        assertThat(lot("1000", "300").roundUp(n("50"))).isEqualByComparingTo("1200");
        assertThat(lot("1000", "300").roundUp(n("1201"))).isEqualByComparingTo("1500");
        assertThat(lot("1000", null).roundUp(n("1000.5"))).isEqualByComparingTo("1000.5");
        assertThat(lot(null, "0.5").roundUp(n("20.1"))).isEqualByComparingTo("20.5");
        assertThat(OrderLot.ANY.roundUp(n("0.00001"))).isEqualByComparingTo("0.0001");
    }

    @Test
    void nothingNeededMeansNothingOrderedEvenWithMinimum() {
        assertThat(lot("1000", "300").roundUp(BigDecimal.ZERO)).isZero();
        assertThat(lot("1000", "300").roundUp(n("-5"))).isZero();
        assertThat(lot("1000", "300").roundUp(null)).isZero();
    }

    @Test
    void registeredMultipleBeatsTheDefaultOne() {
        assertThat(lot("250", null).orMultiple(n("100")).roundUp(n("10"))).isEqualByComparingTo("300");
        assertThat(lot("250", "50").orMultiple(n("100")).roundUp(n("10"))).isEqualByComparingTo("250");
        assertThat(OrderLot.ANY.orMultiple(null).roundUp(n("1.25"))).isEqualByComparingTo("1.25");
    }

    @Test
    void problemsNameWhatIsWrong() {
        assertThat(lot("1000", "300").problems(n("1200"), "个")).isEmpty();
        assertThat(lot("1000.0000", "300").problems(n("500"), "个")).containsExactly("低于起订量 1000 个", "不是 300 个的整数倍");
        assertThat(OrderLot.ANY.problems(n("1"), "kg")).isEmpty();
        assertThat(lot("1000", "300").problems(null, "kg")).isEmpty();
    }
}
