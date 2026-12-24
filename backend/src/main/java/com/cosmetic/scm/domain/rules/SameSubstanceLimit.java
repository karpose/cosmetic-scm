package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/** 同一物质分在多行时按总克数校验限量。复配原料的每个组分算一行，按它在原料里的含量折算。 */
public final class SameSubstanceLimit {

    private SameSubstanceLimit() {
    }

    /** component：复配原料里的组分名，物料本身为空；sharePct：组分在原料里的含量 %，物料本身为空（按全量算）。 */
    public record Line(String name, Set<String> keys, BigDecimal limitPct, BigDecimal qtyPer, String unit, String component, BigDecimal sharePct) {
        public Line(String name, Set<String> keys, BigDecimal limitPct, BigDecimal qtyPer, String unit) {
            this(name, keys, limitPct, qtyPer, unit, null, null);
        }

        String display() {
            return component == null ? name : name + "中的" + component;
        }
    }

    /** 下标从 0 开始，对应原始输入，组和组内各行都按首次出现顺序返回。 */
    public record Excess(List<Integer> indices, BigDecimal totalPct, BigDecimal limitPct, String message) {
    }

    public static List<Excess> check(List<Line> lines, BigDecimal netGrams) {
        if (netGrams == null || netGrams.signum() <= 0) {
            return List.of();
        }
        int[] parent = new int[lines.size()];
        BigDecimal[] grams = new BigDecimal[lines.size()];
        Map<String, Integer> first = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            if (line.keys() == null || line.keys().isEmpty()) continue;
            grams[i] = FormulaCompliance.toGrams(line.qtyPer(), line.unit());
            if (grams[i] == null) continue;
            if (line.sharePct() != null) {
                grams[i] = grams[i].multiply(line.sharePct()).movePointLeft(2);
            }
            // 一个原料可以同时通过 INCI 和 CAS 号把两个已有的组连起来。
            parent[i] = i;
            for (String key : line.keys()) {
                Integer other = first.putIfAbsent(key, i);
                if (other != null) {
                    parent[root(parent, i)] = root(parent, other);
                }
            }
        }
        Map<Integer, List<Integer>> groups = new LinkedHashMap<>();
        for (int i = 0; i < grams.length; i++) {
            if (grams[i] != null) {
                groups.computeIfAbsent(root(parent, i), k -> new ArrayList<>()).add(i);
            }
        }
        List<Excess> out = new ArrayList<>();
        for (List<Integer> indices : groups.values()) {
            // 物料本身单独一行的由 FormulaCompliance 逐行校验，这里只管合计和组分
            if (indices.size() < 2 && lines.get(indices.get(0)).component() == null) continue;
            BigDecimal limit = null;
            BigDecimal sum = BigDecimal.ZERO;
            StringJoiner names = new StringJoiner("、");
            for (int i : indices) {
                Line line = lines.get(i);
                names.add(line.display());
                sum = sum.add(grams[i]);
                if (line.limitPct() != null && (limit == null || line.limitPct().compareTo(limit) < 0)) {
                    limit = line.limitPct();
                }
            }
            if (limit == null) continue;
            BigDecimal pct = sum.multiply(BigDecimal.valueOf(100)).divide(netGrams, 4, RoundingMode.HALF_UP);
            if (pct.compareTo(limit) > 0) {
                String message = names + (indices.size() < 2 ? " 浓度 " : " 是同一种物质，浓度合计 ") + pct.stripTrailingZeros().toPlainString()
                        + "% 超出限量 " + limit.stripTrailingZeros().toPlainString() + "%";
                out.add(new Excess(List.copyOf(indices), pct, limit, message));
            }
        }
        return out;
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }
}
