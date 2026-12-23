package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.cosmetic.scm.domain.rules.FactoryTestRule.Status;

import org.junit.jupiter.api.Test;

class FactoryTestRuleTest {

    @Test
    void needsASpecWithMarkedItemsFirst() {
        assertThat(FactoryTestRule.check(false, List.of(), List.of("外观")).status()).isEqualTo(Status.NO_SPEC);
        assertThat(FactoryTestRule.check(true, List.of(), List.of("外观")).status()).isEqualTo(Status.NOT_MARKED);
        assertThat(FactoryTestRule.ofSpec(true, List.of("外观"))).isEqualTo(Status.OK);
    }

    @Test
    void listsFactoryTestsThatWereNotDone() {
        var r = FactoryTestRule.check(true, List.of("外观", "菌落总数", "pH"), List.of("pH ", "外观", "重金属"));
        assertThat(r.status()).isEqualTo(Status.NOT_TESTED);
        assertThat(r.missing()).containsExactly("菌落总数");
        assertThat(r.description()).isEqualTo("检验记录里缺出厂检验项目：菌落总数");
        assertThat(FactoryTestRule.check(true, List.of("外观"), List.of()).status()).isEqualTo(Status.NOT_TESTED);
        assertThat(FactoryTestRule.check(true, List.of("外观"), List.of("外观", "pH")).status()).isEqualTo(Status.OK);
    }
}
