package com.cosmetic.scm.plm;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.RawMaterialCompositions;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 生效配方在用的原料，只读，只依赖仓库接口。原料资料页、总览和上线检查共用。 */
@Component
@RequiredArgsConstructor
public class RawMaterialUsage {

    private final FormulaVersionRepository versions;
    private final FormulaLineRepository formulaLines;
    private final ItemRepository items;
    private final RawMaterialCompositions compositions;

    /** 每种原料被哪些成品的生效配方用到。 */
    public Map<Long, Set<String>> byMaterial() {
        Map<Long, Long> fgOf = versions.findByStatus(FormulaStatus.EFFECTIVE).stream().collect(Collectors.toMap(FormulaVersion::getId, FormulaVersion::getFgItemId));
        if (fgOf.isEmpty()) {
            return Map.of();
        }
        List<FormulaLine> lines = formulaLines.findByVersionIdIn(fgOf.keySet());
        Set<Long> ids = new HashSet<>(fgOf.values());
        lines.forEach(l -> ids.add(l.getItemId()));
        Map<Long, Item> im = items.findAllById(ids).stream().collect(Collectors.toMap(Item::getId, i -> i));
        Map<Long, Set<String>> out = new HashMap<>();
        for (FormulaLine l : lines) {
            Item fg = im.get(fgOf.get(l.getVersionId()));
            if (im.get(l.getItemId()).getItemType() == ItemType.RM && fg.isActive()) {
                out.computeIfAbsent(l.getItemId(), k -> new TreeSet<>()).add(fg.getCode());
            }
        }
        return out;
    }

    /** 生效配方用到、还没有使用中资料的原料编码。 */
    public List<String> missing() {
        Set<Long> used = byMaterial().keySet();
        if (used.isEmpty()) {
            return List.of();
        }
        Set<Long> done = compositions.approved(used).keySet();
        return items.findAllById(used).stream().filter(i -> !done.contains(i.getId())).map(Item::getCode).sorted().toList();
    }
}
