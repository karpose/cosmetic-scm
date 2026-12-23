package com.cosmetic.scm.master;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.RawMaterialStatus;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 签批过、使用中的原料组成，只读。配方校验、全成分表和产品信息档案共用。 */
@Component
@RequiredArgsConstructor
public class RawMaterialCompositions {

    private final RawMaterialProfileRepository profiles;
    private final RawMaterialComponentRepository components;

    public record Composition(RawMaterialProfile profile, List<RawMaterialComponent> components) {
    }

    /** 按物料分组，同一物料先签批的在前。没有签批过资料的物料不在里面。 */
    public Map<Long, List<Composition>> approved(Collection<Long> itemIds) {
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        List<RawMaterialProfile> found = profiles.findByItemIdInAndStatusOrderById(itemIds, RawMaterialStatus.APPROVED);
        Map<Long, List<RawMaterialComponent>> lines = componentsOf(found);
        Map<Long, List<Composition>> out = new HashMap<>();
        for (RawMaterialProfile p : found) {
            out.computeIfAbsent(p.getItemId(), k -> new ArrayList<>()).add(new Composition(p, lines.getOrDefault(p.getId(), List.of())));
        }
        return out;
    }

    public Map<Long, List<RawMaterialComponent>> componentsOf(Collection<RawMaterialProfile> list) {
        return list.isEmpty() ? Map.of() : components.findByProfileIdInOrderByProfileIdAscLineNoAsc(list.stream().map(RawMaterialProfile::getId).toList())
                .stream().collect(Collectors.groupingBy(RawMaterialComponent::getProfileId));
    }
}
