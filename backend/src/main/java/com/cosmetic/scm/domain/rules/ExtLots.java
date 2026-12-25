package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 工厂代采物料的批号登记：一种物料可以用好几个批号，每个批号一行，都要进批次谱系，
 * 否则按漏掉的那个批号追溯查不到成品。受托厂申报和品牌方完工登记用同一套检查。
 */
public final class ExtLots {

    private ExtLots() {
    }

    public record Lot(Long itemId, String extBatchNo, BigDecimal qty) {
    }

    /**
     * 登记有问题时返回提示，没有问题返回空。
     *
     * @param required 这张单要工厂代采的物料（id 和名称），不在里面的不收，提示里也不写它的名称
     */
    public static Optional<String> problem(Collection<Lot> lots, Map<Long, String> required) {
        return problem(lots, required, true);
    }

    /** @param all 每种都要登记；返工单只登记返工时另外用到的，为假 */
    public static Optional<String> problem(Collection<Lot> lots, Map<Long, String> required, boolean all) {
        Set<Long> given = new HashSet<>();
        Set<List<Object>> seen = new HashSet<>();
        for (Lot l : lots) {
            String name = required.get(l.itemId());
            if (name == null) {
                return Optional.of("登记的批号里有不属于这张单的工厂代采物料，请刷新页面后重新填写");
            }
            if (!seen.add(List.of(l.itemId(), l.extBatchNo().trim()))) {
                return Optional.of(name + " 的批号 " + l.extBatchNo().trim() + " 填了两行，请合并成一行");
            }
            given.add(l.itemId());
        }
        return !all ? Optional.empty() : required.entrySet().stream().filter(e -> !given.contains(e.getKey())).findFirst()
                .map(e -> "请登记代采物料 " + e.getValue() + " 的批号和用量");
    }
}
