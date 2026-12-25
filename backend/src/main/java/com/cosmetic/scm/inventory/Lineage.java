package com.cosmetic.scm.inventory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 沿批次谱系一层层往上、往下找。返工的成品是用另一批成品做的，只看一层会漏掉原来那批用的物料，
 * 或者漏掉返工后又发出去的数量。按层批量查，一般一两层就到头。
 */
public final class Lineage {

    private Lineage() {
    }

    /** 每个批次全部上游的谱系行，近的在前。 */
    public static Map<Long, List<BatchGenealogy>> upstream(GenealogyRepository genealogy, Collection<Long> batchIds) {
        Map<Long, List<BatchGenealogy>> byChild = new HashMap<>();
        Set<Long> seen = new HashSet<>(batchIds);
        Collection<Long> level = List.copyOf(seen);
        while (!level.isEmpty()) {
            Set<Long> next = new LinkedHashSet<>();
            for (BatchGenealogy g : genealogy.findByChildBatchIdIn(level)) {
                byChild.computeIfAbsent(g.getChildBatchId(), k -> new ArrayList<>()).add(g);
                if (g.getParentBatchId() != null && seen.add(g.getParentBatchId())) {
                    next.add(g.getParentBatchId());
                }
            }
            level = next;
        }
        Map<Long, List<BatchGenealogy>> out = new LinkedHashMap<>();
        for (Long id : batchIds) {
            out.computeIfAbsent(id, k -> walk(k, byChild));
        }
        return out;
    }

    public static List<BatchGenealogy> upstream(GenealogyRepository genealogy, Long batchId) {
        return upstream(genealogy, List.of(batchId)).get(batchId);
    }

    private static List<BatchGenealogy> walk(Long root, Map<Long, List<BatchGenealogy>> byChild) {
        List<BatchGenealogy> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>(Set.of(root));
        List<Long> level = List.of(root);
        while (!level.isEmpty()) {
            List<BatchGenealogy> lines = level.stream().flatMap(id -> byChild.getOrDefault(id, List.of()).stream()).toList();
            out.addAll(lines);
            level = lines.stream().map(BatchGenealogy::getParentBatchId).filter(Objects::nonNull).filter(seen::add).toList();
        }
        return out;
    }

    /** 用到这些批次的全部下游批次，不含它们自己。 */
    public static Set<Long> downstream(GenealogyRepository genealogy, Collection<Long> batchIds) {
        Set<Long> seen = new HashSet<>(batchIds);
        Set<Long> out = new LinkedHashSet<>();
        Collection<Long> level = List.copyOf(seen);
        while (!level.isEmpty()) {
            List<Long> next = genealogy.findByParentBatchIdIn(level).stream().map(BatchGenealogy::getChildBatchId).filter(seen::add).toList();
            out.addAll(next);
            level = next;
        }
        return out;
    }

    /** 返工前的批次：谱系里和成品是同一种物料的上游，从近到远。正常生产的成品没有。 */
    public static List<Long> reworkedFrom(Long itemId, List<BatchGenealogy> upstream) {
        return upstream.stream().filter(g -> g.getItemId().equals(itemId)).map(BatchGenealogy::getParentBatchId).filter(Objects::nonNull).distinct().toList();
    }
}
