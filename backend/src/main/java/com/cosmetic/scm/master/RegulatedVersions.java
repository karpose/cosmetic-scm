package com.cosmetic.scm.master;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 同一物质的目录条目按施行日期分版本，某一天有效的是施行日期不晚于那天的最新一版。
 * 不存“当前版本”，每次按日期算，到施行日不用跑任务就换成新的。
 */
final class RegulatedVersions {

    /** 没登记施行日期的算最早；日期相同取后建的。 */
    private static final Comparator<RegulatedSubstance> BY_DATE = Comparator
            .comparing(RegulatedSubstance::getEffectiveFrom, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparingInt(RegulatedSubstance::getVersionNo);

    private RegulatedVersions() {
    }

    static boolean startedBy(RegulatedSubstance s, LocalDate on) {
        return s.getEffectiveFrom() == null || !s.getEffectiveFrom().isAfter(on);
    }

    /** 一种物质在某一天有效的一版。 */
    static Optional<RegulatedSubstance> inForce(Collection<RegulatedSubstance> versions, LocalDate on) {
        return versions.stream().filter(RegulatedSubstance::isActive).filter(s -> startedBy(s, on)).max(BY_DATE);
    }

    /** 多种物质在某一天有效的条目，按对照键。传入的要包含这些物质的全部在用版本，否则会把已被代替的当成有效。 */
    static Map<String, RegulatedSubstance> inForceByKey(Collection<RegulatedSubstance> all, LocalDate on) {
        Map<String, RegulatedSubstance> out = new HashMap<>();
        for (RegulatedSubstance s : all) {
            if (s.isActive() && startedBy(s, on)) {
                out.merge(s.getInciKey(), s, (a, b) -> BY_DATE.compare(a, b) >= 0 ? a : b);
            }
        }
        return out;
    }

    /** 导入的一行要改哪一版：将来施行的找同一施行日期的；已施行的找现行的，都停用了就找最近停用的。没有就新建一版。 */
    static Optional<RegulatedSubstance> target(List<RegulatedSubstance> versions, LocalDate effectiveFrom, LocalDate today) {
        if (effectiveFrom != null && effectiveFrom.isAfter(today)) {
            return versions.stream().filter(s -> effectiveFrom.equals(s.getEffectiveFrom()))
                    .max(Comparator.comparing(RegulatedSubstance::isActive).thenComparing(RegulatedSubstance::getVersionNo));
        }
        return inForce(versions, today).or(() -> versions.stream().filter(s -> startedBy(s, today)).max(BY_DATE));
    }
}
