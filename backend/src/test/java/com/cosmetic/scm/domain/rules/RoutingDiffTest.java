package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.cosmetic.scm.domain.rules.RoutingDiff.Step;

import org.junit.jupiter.api.Test;

class RoutingDiffTest {

    private static final Step WEIGH = new Step("称量", "双人复核", true, null, null, null, null, false, true);
    private static final Step MIX = new Step("乳化", null, false, "温度", new BigDecimal("70"), new BigDecimal("80.0"), "℃", true, true);
    private static final Step FILL = new Step("灌装", null, false, "净含量", new BigDecimal("50"), null, "g", true, false);

    @Test
    void sameContentHasNoDifference() {
        assertThat(RoutingDiff.between(List.of(WEIGH, MIX), List.of(WEIGH, MIX))).isEmpty();
        // 80.0 和 80 是一样的
        assertThat(RoutingDiff.between(List.of(MIX), List.of(new Step("乳化", null, false, "温度", new BigDecimal("70"), new BigDecimal("80"), "℃", true, true)))).isEmpty();
    }

    @Test
    void listsWhatChangedByName() {
        Step hotter = new Step("乳化", "慢速", true, "温度", new BigDecimal("70"), new BigDecimal("90"), "℃", false, true);
        assertThat(RoutingDiff.between(List.of(WEIGH, MIX), List.of(WEIGH, hotter))).containsExactly(
                "“乳化”过程检验 温度 70–80 ℃ → 温度 70–90 ℃，关键工序 否 → 是，须记录设备 是 → 否，操作要求 （空） → “慢速”");
        assertThat(RoutingDiff.between(List.of(WEIGH, MIX), List.of(WEIGH, FILL, MIX))).containsExactly("新增第 2 道“灌装”，净含量 不低于 50 g");
        assertThat(RoutingDiff.between(List.of(WEIGH, MIX), List.of(MIX))).containsExactly("删除工序“称量”");
        assertThat(RoutingDiff.between(List.of(WEIGH, MIX), List.of(MIX, WEIGH))).containsExactly("工序顺序改为 乳化 → 称量");
        assertThat(RoutingDiff.between(List.of(), List.of(WEIGH))).containsExactly("新增第 1 道“称量”（关键）");
    }
}
