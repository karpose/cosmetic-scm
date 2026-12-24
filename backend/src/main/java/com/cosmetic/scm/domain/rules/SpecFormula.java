package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 同一产品几个规格的配方：原料和含量相同，每件用量按净含量折算；包材各用各的。
 * 折算有舍入，手工录入的单耗也常常只写几位小数，所以相差不超过 0.5% 的算一致。
 */
public final class SpecFormula {

    /** 单耗的小数位，和 DECIMAL(18,6) 一致。 */
    private static final int SCALE = 6;
    private static final BigDecimal UNIT = BigDecimal.ONE.movePointLeft(SCALE);
    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    private SpecFormula() {
    }

    /** 不一致的一种原料。expected 为空：主规格没有这种原料；actual 为空：这个规格少了这种原料。 */
    public record Diff(Long itemId, BigDecimal expected, BigDecimal actual) {
    }

    /** 主规格每件用 qty，净含量是 mainNet 的，换成净含量 net 的每件用多少。 */
    public static BigDecimal scale(BigDecimal qty, BigDecimal mainNet, BigDecimal net) {
        return qty.multiply(net).divide(mainNet, SCALE, RoundingMode.HALF_UP);
    }

    /** main、spec 是原料的每件用量，按物料 id。 */
    public static List<Diff> diff(Map<Long, BigDecimal> main, BigDecimal mainNet, Map<Long, BigDecimal> spec, BigDecimal net) {
        List<Diff> out = new ArrayList<>();
        main.forEach((id, qty) -> {
            BigDecimal expected = scale(qty, mainNet, net);
            BigDecimal actual = spec.get(id);
            if (actual == null || actual.subtract(expected).abs().compareTo(expected.multiply(TOLERANCE).max(UNIT)) > 0) {
                out.add(new Diff(id, expected, actual));
            }
        });
        spec.forEach((id, qty) -> {
            if (!main.containsKey(id)) {
                out.add(new Diff(id, null, qty));
            }
        });
        return out;
    }
}
