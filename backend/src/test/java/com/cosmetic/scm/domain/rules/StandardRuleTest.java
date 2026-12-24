package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.cosmetic.scm.domain.rules.StandardRule.Indicator;
import com.cosmetic.scm.domain.rules.StandardRule.Tested;

import org.junit.jupiter.api.Test;

class StandardRuleTest {

    private static BigDecimal d(String s) {
        return s == null ? null : new BigDecimal(s);
    }

    private static List<String> check(String min, String max, boolean everyBatch, String specMin, String specMax, String unit, boolean factory) {
        return StandardRule.problems(List.of(new Indicator("pH 值", d(min), d(max), "mg/kg", everyBatch)), List.of(new Tested("PH值", d(specMin), d(specMax), unit, factory)));
    }

    @Test
    void qualitySpecMayBeStricterButNotWider() {
        assertThat(check("5", "7", false, "5.0", "7", "mg/kg", false)).isEmpty();
        assertThat(check("5", "7", false, "5.5", "6.5", "MG/KG", false)).isEmpty();
        assertThat(check("5", "7", false, "5", "7.1", "mg/kg", false)).singleElement().asString().contains("宽");
        assertThat(check("5", "7", false, null, "7", "mg/kg", false)).singleElement().asString().contains("宽");
        assertThat(check(null, "7", false, "5", "7", "mg/kg", false)).isEmpty();
        assertThat(check("5", "7", false, null, null, "mg/kg", false)).singleElement().asString().contains("没有上下限");
        assertThat(check("5", "7", false, "5", "9", "%", false)).singleElement().asString().contains("人工核对");
        // 文字要求没法比
        assertThat(check(null, null, false, null, "9", "mg/kg", false)).isEmpty();
    }

    @Test
    void everyBatchTestMustBeAFactoryTest() {
        assertThat(check("5", "7", true, "5", "7", "mg/kg", true)).isEmpty();
        assertThat(check("5", "7", true, "5", "7", "mg/kg", false)).singleElement().asString().contains("没有标成出厂检验项目");
        assertThat(StandardRule.problems(List.of(new Indicator("微生物", null, null, null, true)), List.of())).singleElement().asString().contains("没有这一项");
        assertThat(StandardRule.problems(List.of(new Indicator("重金属", null, d("10"), null, false)), List.of())).isEmpty();
    }
}
