package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.domain.rules.PrepaymentRule.Available;

import org.junit.jupiter.api.Test;

class PrepaymentRuleTest {

    private static BigDecimal n(String v) {
        return new BigDecimal(v);
    }

    @Test
    void usesOnlyThePrepaymentsOfOrdersInTheStatement() {
        assertThat(PrepaymentRule.allocate(n("1000"), Map.of("PO:1", n("1000")), List.of(new Available(1L, "PO:1", n("300")), new Available(2L, "PO:2", n("500")))))
                .containsExactly(Map.entry(1L, n("300")));
    }

    @Test
    void neverMoreThanTheOrderOrTheUnpaidAmount() {
        // 采购单 1 这次只到了 100，预付款剩下的留给下一张
        assertThat(PrepaymentRule.allocate(n("900"), Map.of("PO:1", n("100"), "PO:2", n("800")),
                List.of(new Available(1L, "PO:1", n("80")), new Available(2L, "PO:1", n("50")), new Available(3L, "PO:2", n("900")))))
                .containsExactly(Map.entry(1L, n("80")), Map.entry(2L, n("20")), Map.entry(3L, n("800")));
        // 有扣减的，合计不超过未付
        assertThat(PrepaymentRule.allocate(n("60"), Map.of("PO:1", n("100")), List.of(new Available(1L, "PO:1", n("100"))))).containsExactly(Map.entry(1L, n("60")));
    }

    @Test
    void creditOnlyOrdersGetNothing() {
        assertThat(PrepaymentRule.allocate(n("50"), Map.of("PO:1", n("-20"), "PO:2", n("70")), List.of(new Available(1L, "PO:1", n("100"))))).isEmpty();
        assertThat(PrepaymentRule.allocate(n("-50"), Map.of("PO:1", n("70")), List.of(new Available(1L, "PO:1", n("100"))))).isEmpty();
    }
}
