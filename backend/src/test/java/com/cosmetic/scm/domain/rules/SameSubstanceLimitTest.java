package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import com.cosmetic.scm.domain.rules.SameSubstanceLimit.Line;

import org.junit.jupiter.api.Test;

class SameSubstanceLimitTest {

    private static final BigDecimal NET = new BigDecimal("100");

    private Line line(String name, String qty, String unit, String limit, String... keys) {
        return new Line(name, Set.of(keys), limit == null ? null : new BigDecimal(limit), new BigDecimal(qty), unit);
    }

    @Test
    void lateBridgeMergesGroupsAndPreservesInputOrder() {
        var result = SameSubstanceLimit.check(List.of(
                line("甲", "0.0006", "kg", "2", "inci:a"),
                line("丁", "1", "g", "1", "id:2"),
                line("乙", "600", "mg", null, "cas:b"),
                line("戊", "1", "g", null, "id:2"),
                line("丙", "0.6", "克", "1.00", "inci:a", "cas:b")), NET);
        assertThat(result).hasSize(2);
        assertThat(result.get(0).indices()).containsExactly(0, 2, 4);
        assertThat(result.get(0).totalPct()).isEqualByComparingTo("1.8");
        assertThat(result.get(0).limitPct()).isEqualByComparingTo("1");
        assertThat(result.get(0).message()).isEqualTo("甲、乙、丙 是同一种物质，浓度合计 1.8% 超出限量 1%");
        assertThat(result.get(1).indices()).containsExactly(1, 3);
    }

    @Test
    void roundsOnlyOnceAfterSummingGrams() {
        Line a = line("甲", "0.250012", "g", "1", "a");
        Line b = line("乙", "0.250013", "g", null, "a");
        // 50 克净含量，单行舍入各为 0.5000%，合计 1.00005% 要进位。
        var result = SameSubstanceLimit.check(List.of(a, b), new BigDecimal("50"));
        assertThat(result.get(0).totalPct()).isEqualByComparingTo("1.0001");
        assertThat(SameSubstanceLimit.check(List.of(a, a), new BigDecimal("50"))).isEmpty();
    }

    @Test
    void ignoresEqualLimitMissingLimitsAndSingleLines() {
        assertThat(SameSubstanceLimit.check(List.of(
                line("甲", "0.4", "g", "1", "a"), line("乙", "0.6", "g", null, "a"),
                line("丙", "2", "g", null, "b"), line("丁", "2", "g", null, "b"),
                line("戊", "2", "g", "1", "c")), NET)).isEmpty();
    }

    @Test
    void excludedLinesCannotJoinOrBridgeGroups() {
        assertThat(SameSubstanceLimit.check(List.of(
                line("甲", "0.9", "g", "1", "a"), line("乙", "0.9", "g", "1", "b"),
                line("丙", "1", "mL", "1", "a", "b"), line("丁", "2", "g", "1"),
                line("戊", "2", "g", "1"), new Line("己", Set.of("a", "b"), null, null, "g")), NET)).isEmpty();
    }

    @Test
    void skipsMissingOrNonPositiveNetWeight() {
        var lines = List.of(line("甲", "1", "g", "1", "a"), line("乙", "1", "g", "1", "a"));
        assertThat(SameSubstanceLimit.check(lines, null)).isEmpty();
        assertThat(SameSubstanceLimit.check(lines, BigDecimal.ZERO)).isEmpty();
        assertThat(SameSubstanceLimit.check(lines, BigDecimal.ONE.negate())).isEmpty();
    }
}
