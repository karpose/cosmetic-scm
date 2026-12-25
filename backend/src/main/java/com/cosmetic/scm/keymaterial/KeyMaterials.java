package com.cosmetic.scm.keymaterial;

import java.util.List;

import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.KeyMaterialStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.rules.KeyMaterialRule.State;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 核对关键原料有没有留样：检验放行、总览和页面共用。只读，只依赖仓库接口。 */
@Component
@RequiredArgsConstructor
public class KeyMaterials {

    private final KeyMaterialRepository entries;
    private final RawSampleRepository samples;
    private final PurchaseRuleRepository rules;

    /** 采购规则：关键原料没有留样的不能检验放行。 */
    public boolean required() {
        return rules.current().isRequireRawSample();
    }

    /** 不是采购来的批次、不在关键原料目录内的物料为 null。 */
    public State status(Batch b) {
        if (b.getSourceType() != SourceType.PO || entries.findFirstByItemIdAndStatus(b.getItemId(), KeyMaterialStatus.APPROVED).isEmpty()) {
            return null;
        }
        return samples.findByDupKey(b.getId()).isPresent() ? State.OK : State.MISSING;
    }

    /** 该留样还没留的批次，还有库存的。 */
    public List<Batch> missing() {
        return samples.withoutSample(KeyMaterialStatus.APPROVED, SourceType.PO, BatchStatus.QUARANTINE, List.of(BatchStatus.RELEASED, BatchStatus.FROZEN));
    }
}
