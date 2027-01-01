package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 两版工艺路线差在哪里，给签批人看，也写进审计。按工序名称对应，不按序号，否则中间插一道后面全算改过。 */
public final class RoutingDiff {

    private RoutingDiff() {
    }

    public record Step(String name, String instruction, boolean critical, String ipcName, BigDecimal ipcMin, BigDecimal ipcMax, String ipcUnit,
                       boolean requiresEquipment, boolean bulkStep, String ipcSummary) {

        public Step(String name, String instruction, boolean critical, String ipcName, BigDecimal ipcMin, BigDecimal ipcMax, String ipcUnit,
                    boolean requiresEquipment, boolean bulkStep) {
            this(name, instruction, critical, ipcName, ipcMin, ipcMax, ipcUnit, requiresEquipment, bulkStep, null);
        }
    }

    /** 没有差别返回空。before 为空是首版。 */
    public static List<String> between(List<Step> before, List<Step> after) {
        Map<String, Step> old = keyed(before);
        Map<String, Step> now = keyed(after);
        List<String> out = new ArrayList<>();
        old.forEach((k, s) -> {
            if (!now.containsKey(k)) {
                out.add("删除工序“" + s.name() + "”");
            }
        });
        int no = 0;
        for (Map.Entry<String, Step> e : now.entrySet()) {
            no++;
            Step a = old.get(e.getKey());
            Step b = e.getValue();
            if (a == null) {
                String lim = limits(b);
                out.add("新增第 " + no + " 道“" + b.name() + "”" + (b.critical() ? "（关键）" : "") + ("无".equals(lim) ? "" : "，" + lim));
                continue;
            }
            List<String> changed = new ArrayList<>();
            if (!Objects.equals(limits(a), limits(b))) {
                changed.add("过程检验 " + limits(a) + " → " + limits(b));
            }
            flag(changed, "关键工序", a.critical(), b.critical());
            flag(changed, "须记录设备", a.requiresEquipment(), b.requiresEquipment());
            flag(changed, "配制工序", a.bulkStep(), b.bulkStep());
            if (!Objects.equals(a.instruction(), b.instruction())) {
                changed.add("操作要求 " + text(a.instruction()) + " → " + text(b.instruction()));
            }
            if (!changed.isEmpty()) {
                out.add("“" + b.name() + "”" + String.join("，", changed));
            }
        }
        List<String> common = now.keySet().stream().filter(old::containsKey).toList();
        if (!common.equals(old.keySet().stream().filter(now::containsKey).toList())) {
            out.add("工序顺序改为 " + String.join(" → ", after.stream().map(Step::name).toList()));
        }
        return out;
    }

    /** 过程检验的项目和限度；不检的写“无”。 */
    public static String limits(Step s) {
        if (s.ipcSummary() != null && !s.ipcSummary().isBlank()) {
            return s.ipcSummary();
        }
        if (s.ipcName() == null) {
            return "无";
        }
        String unit = s.ipcUnit() == null ? "" : " " + s.ipcUnit();
        String range = s.ipcMin() != null && s.ipcMax() != null ? plain(s.ipcMin()) + "–" + plain(s.ipcMax())
                : s.ipcMin() != null ? "不低于 " + plain(s.ipcMin()) : "不高于 " + plain(s.ipcMax());
        return s.ipcName() + " " + range + unit;
    }

    private static Map<String, Step> keyed(List<Step> steps) {
        Map<String, Integer> seen = new HashMap<>();
        Map<String, Step> out = new LinkedHashMap<>();
        for (Step s : steps) {
            out.put(s.name() + "#" + seen.merge(s.name(), 1, Integer::sum), s);
        }
        return out;
    }

    private static void flag(List<String> out, String label, boolean a, boolean b) {
        if (a != b) {
            out.add(label + " " + (a ? "是" : "否") + " → " + (b ? "是" : "否"));
        }
    }

    private static String text(String s) {
        return s == null ? "（空）" : "“" + s + "”";
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
