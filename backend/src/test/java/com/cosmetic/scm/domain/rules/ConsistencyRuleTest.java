package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Set;

import com.cosmetic.scm.domain.rules.ConsistencyRule.Basis;
import com.cosmetic.scm.domain.rules.ConsistencyRule.Reviewed;
import com.cosmetic.scm.domain.rules.ConsistencyRule.State;

import org.junit.jupiter.api.Test;

class ConsistencyRuleTest {

    private static final LocalDate DAY = LocalDate.of(2026, 1, 31);
    private static final Basis BASIS = new Basis(1L, 2L, Set.of(3L));

    @Test
    void stateFollowsLatestConclusionThenContentThenInterval() {
        Reviewed passed = new Reviewed(true, DAY, BASIS);
        assertThat(ConsistencyRule.state(null, BASIS, DAY, 12)).isEqualTo(State.NONE);
        assertThat(ConsistencyRule.state(new Reviewed(false, DAY, BASIS), BASIS, DAY, 12)).isEqualTo(State.FAILED);
        assertThat(ConsistencyRule.state(passed, new Basis(9L, 2L, Set.of(3L)), DAY, 12)).isEqualTo(State.CHANGED);
        // 截止日当天不算超期
        assertThat(ConsistencyRule.state(passed, BASIS, LocalDate.of(2026, 2, 28), 1)).isEqualTo(State.OK);
        assertThat(ConsistencyRule.state(passed, BASIS, LocalDate.of(2026, 3, 1), 1)).isEqualTo(State.DUE);
        assertThat(State.DUE.isUncovered()).isFalse();
        assertThat(State.CHANGED.isUncovered()).isTrue();
    }

    @Test
    void changesNameEveryPartThatDiffers() {
        assertThat(ConsistencyRule.changes(BASIS, BASIS)).isEmpty();
        assertThat(ConsistencyRule.changes(BASIS, new Basis(1L, 5L, Set.of()))).containsExactly("注册备案", "标签设计稿");
    }
}
