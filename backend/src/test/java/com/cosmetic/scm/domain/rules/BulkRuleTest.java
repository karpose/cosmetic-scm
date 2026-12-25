package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class BulkRuleTest {

    private static final BigDecimal KG = new BigDecimal("1000");
    private static final BigDecimal NET = new BigDecimal("30");

    @Test
    void onlyWeightUnits() {
        assertThat(BulkRule.grams("kg")).contains(KG);
        assertThat(BulkRule.grams(" G ")).contains(BigDecimal.ONE);
        assertThat(BulkRule.grams("瓶")).isEmpty();
        assertThat(BulkRule.grams(null)).isEmpty();
    }

    /** 每瓶 30 g，用 0.02 kg 甘油：1000 瓶的料体 30 kg，正好用 20 kg，折算的尾数不能多出 0.0001。 */
    @Test
    void convertsBetweenPiecesAndWeight() {
        BigDecimal bulk = BulkRule.bulkPerPiece(NET, KG);
        assertThat(bulk).isEqualByComparingTo("0.03");
        BigDecimal raw = BulkRule.rawPerUnit(new BigDecimal("0.02"), NET, KG);
        assertThat(raw.multiply(new BigDecimal("30")).setScale(4, RoundingMode.UP)).isEqualByComparingTo("20");
        assertThat(BulkRule.pieces(new BigDecimal("30.02"), NET, KG)).isEqualByComparingTo("1000");
        assertThat(BulkRule.pieces(new BigDecimal("0.01"), NET, KG)).isEqualByComparingTo("0");
    }

    /** 有效期从最早一批料体的配制日期算；料体没有日期的按灌装日期。 */
    @Test
    void shelfLifeStartsWhenTheOldestBulkWasMade() {
        LocalDate filled = LocalDate.of(2026, 3, 20);
        LocalDate a = LocalDate.of(2026, 3, 5);
        LocalDate b = LocalDate.of(2026, 3, 1);
        assertThat(BulkRule.shelfStart(filled, java.util.Arrays.asList(a, null, b))).isEqualTo(b);
        assertThat(BulkRule.shelfStart(filled, java.util.List.of())).isEqualTo(filled);
    }

    @Test
    void fillingInsideTheUsePeriod() {
        LocalDate made = LocalDate.of(2026, 3, 1);
        LocalDate useBy = BulkRule.useBy(made, 30);
        assertThat(useBy).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(BulkRule.fillingProblem("B1", useBy, made, useBy)).isEmpty();
        assertThat(BulkRule.fillingProblem("B1", made, made, useBy)).isEmpty();
        assertThat(BulkRule.fillingProblem("B1", useBy.plusDays(1), made, useBy)).hasValueSatisfying(m -> assertThat(m).contains("使用期限", "不合格品"));
        assertThat(BulkRule.fillingProblem("B1", made.minusDays(1), made, useBy)).hasValueSatisfying(m -> assertThat(m).contains("早于"));
    }
}
