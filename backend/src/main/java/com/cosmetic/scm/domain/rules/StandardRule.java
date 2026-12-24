package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 产品执行的标准和质量标准（批次检验用的内控标准）对照：内控标准可以更严，不能更宽；
 * 质量管理措施写了“产品逐批检验”的指标，要是出厂检验项目。按项目名称比较，不分大小写和空格。
 */
public final class StandardRule {

    private StandardRule() {
    }

    /** 执行的标准里的一项指标。everyBatch：质量管理措施有“产品逐批检验”。 */
    public record Indicator(String name, BigDecimal min, BigDecimal max, String unit, boolean everyBatch) {
    }

    /** 质量标准里的一个检测项目。 */
    public record Tested(String name, BigDecimal min, BigDecimal max, String unit, boolean factoryTest) {
    }

    public static List<String> problems(List<Indicator> standard, List<Tested> spec) {
        Map<String, Tested> byName = spec.stream().collect(Collectors.toMap(t -> key(t.name()), Function.identity(), (a, b) -> a));
        List<String> out = new ArrayList<>();
        for (Indicator i : standard) {
            Tested t = byName.get(key(i.name()));
            if (i.everyBatch() && (t == null || !t.factoryTest())) {
                out.add(i.name() + (t == null ? "要逐批检验，质量标准里没有这一项" : "要逐批检验，质量标准没有标成出厂检验项目"));
            }
            if (t == null || !SpecLimit.hasLimits(i.min(), i.max())) {
                continue;
            }
            if (!SpecLimit.hasLimits(t.min(), t.max())) {
                out.add(i.name() + "在质量标准里没有上下限，执行的标准是 " + SpecLimit.text(i.min(), i.max(), i.unit()));
            } else if (!key(i.unit()).equals(key(t.unit()))) {
                out.add(i.name() + "的单位和质量标准不同，请人工核对");
            } else if (wider(i, t)) {
                out.add(i.name() + "在质量标准里是 " + SpecLimit.text(t.min(), t.max(), t.unit()) + "，比执行的标准 " + SpecLimit.text(i.min(), i.max(), i.unit()) + " 宽");
            }
        }
        return out;
    }

    private static boolean wider(Indicator i, Tested t) {
        return i.max() != null && (t.max() == null || t.max().compareTo(i.max()) > 0)
                || i.min() != null && (t.min() == null || t.min().compareTo(i.min()) < 0);
    }

    private static String key(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
}
