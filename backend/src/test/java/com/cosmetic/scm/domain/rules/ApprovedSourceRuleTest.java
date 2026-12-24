package com.cosmetic.scm.domain.rules;

import static com.cosmetic.scm.domain.rules.ApprovedSourceRule.forBatch;
import static com.cosmetic.scm.domain.rules.ApprovedSourceRule.forOrder;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.cosmetic.scm.domain.ApprovedMaterialStatus;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule.Entry;
import com.cosmetic.scm.domain.rules.ApprovedSourceRule.State;

import org.junit.jupiter.api.Test;

class ApprovedSourceRuleTest {

    private static Entry e(String maker, ApprovedMaterialStatus status) {
        return new Entry(maker, status);
    }

    private static final Entry A = e("甲厂", ApprovedMaterialStatus.APPROVED);
    private static final Entry B_REMOVED = e("乙厂", ApprovedMaterialStatus.RETIRED);

    @Test
    void anyListedMakerIsEnoughWhenTheOrderNamesNone() {
        assertThat(forOrder(List.of(A, B_REMOVED), null)).isEqualTo(State.LISTED);
        assertThat(forOrder(List.of(A, B_REMOVED), "甲厂")).isEqualTo(State.LISTED);
    }

    @Test
    void aRemovedMakerStaysRemovedEvenIfAnotherIsListed() {
        assertThat(forOrder(List.of(A, B_REMOVED), "乙厂")).isEqualTo(State.REMOVED);
        assertThat(forOrder(List.of(B_REMOVED), null)).isEqualTo(State.REMOVED);
        assertThat(forOrder(List.of(B_REMOVED, e("乙厂", ApprovedMaterialStatus.PENDING)), "乙厂")).as("重新登记了但还没签批").isEqualTo(State.REMOVED);
        assertThat(forOrder(List.of(B_REMOVED, e("乙厂", ApprovedMaterialStatus.APPROVED)), "乙厂")).as("替换过旧记录").isEqualTo(State.LISTED);
    }

    @Test
    void otherStates() {
        assertThat(forOrder(List.of(), "甲厂")).isEqualTo(State.NONE);
        assertThat(forOrder(List.of(A), "丙厂")).isEqualTo(State.OTHER_MAKER);
        assertThat(forOrder(List.of(e("甲厂", ApprovedMaterialStatus.PENDING)), null)).isEqualTo(State.PENDING);
        assertThat(forOrder(List.of(e("甲厂", ApprovedMaterialStatus.REJECTED)), "甲厂")).isEqualTo(State.NONE);
    }

    @Test
    void aBatchNeedsItsMaker() {
        assertThat(forBatch(List.of(A), " ")).isEqualTo(State.MAKER_UNKNOWN);
        assertThat(forBatch(List.of(A), "甲厂")).isEqualTo(State.LISTED);
        assertThat(forBatch(List.of(), null)).isEqualTo(State.NONE);
    }

    @Test
    void namesIgnoreSpacesWidthAndCase() {
        assertThat(ApprovedSourceRule.makerKey(" ＡＢＣ 化工（上海） ")).isEqualTo(ApprovedSourceRule.makerKey("abc化工(上海)"));
        assertThat(ApprovedSourceRule.makerKey(null)).isEmpty();
    }

    @Test
    void onlyRemovedBlocksOrdersByDefault() {
        for (State s : State.values()) {
            assertThat(ApprovedSourceRule.blocksOrder(s, false)).as(s.name()).isEqualTo(s == State.REMOVED);
            assertThat(ApprovedSourceRule.blocksRelease(s, false)).as(s.name()).isFalse();
            assertThat(ApprovedSourceRule.blocksOrder(s, true)).as(s.name()).isEqualTo(s != State.LISTED);
            assertThat(ApprovedSourceRule.blocksRelease(s, true)).as(s.name()).isEqualTo(s != State.LISTED);
        }
    }
}
