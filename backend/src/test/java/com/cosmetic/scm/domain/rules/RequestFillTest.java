package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.domain.rules.RequestFill.Link;
import com.cosmetic.scm.domain.rules.RequestFill.Share;
import com.cosmetic.scm.domain.rules.RequestFill.Supply;

import org.junit.jupiter.api.Test;

class RequestFillTest {

    private static BigDecimal n(String v) {
        return new BigDecimal(v);
    }

    @Test
    void onlyWhatStillCountsOnTheOrder() {
        assertThat(RequestFill.supply(n("10"), n("0"), false, false)).isEqualTo(new Supply(n("10"), n("0")));
        // 超收按实收
        assertThat(RequestFill.supply(n("10"), n("12"), false, false)).isEqualTo(new Supply(n("12"), n("12")));
        // 取消的不算，提前关闭的只算收到的
        assertThat(RequestFill.supply(n("10"), n("0"), true, false).ordered()).isEqualByComparingTo("0");
        assertThat(RequestFill.supply(n("10"), n("4"), false, true)).isEqualTo(new Supply(n("4"), n("4")));
    }

    @Test
    void earlierLinksAreServedFirst() {
        Map<Long, Share> out = RequestFill.allocate(List.of(new Link(2L, 7L, n("6")), new Link(1L, 7L, n("5")), new Link(3L, 8L, n("1"))),
                Map.of(7L, new Supply(n("8"), n("6")), 8L, new Supply(n("9"), n("0"))));
        assertThat(out.get(1L)).isEqualTo(new Share(n("5"), n("5")));
        assertThat(out.get(2L)).isEqualTo(new Share(n("3"), n("1")));
        // 多订的不归申请
        assertThat(out.get(3L)).isEqualTo(new Share(n("1"), n("0")));
    }

    @Test
    void anOrderIsSplitInTheGivenSequence() {
        assertThat(RequestFill.split(List.of(n("3"), n("4"), n("5")), n("6"))).containsExactly(n("3"), n("3"), n("0"));
        assertThat(RequestFill.split(List.of(n("3"), n("4")), n("10"))).containsExactly(n("3"), n("4"));
    }
}
