package com.cosmetic.scm.purchase;

import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule.Status;
import com.cosmetic.scm.inventory.Batch;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 检验放行前核对来料验收记录。只读，只依赖仓库接口。 */
@Component
@RequiredArgsConstructor
public class ReceiptChecks {

    private final ReceiptCheckRepository checks;
    private final PurchaseRuleRepository rules;

    /** 采购规则：没有验收记录的不能检验放行。 */
    public boolean required() {
        return rules.current().isRequireReceiptCheck();
    }

    /** 不是采购来的批次为 null。 */
    public Status status(Batch b) {
        if (b.getSourceType() != SourceType.PO) {
            return null;
        }
        return checks.findByDupKey(b.getId()).map(ReceiptCheck::status).orElse(Status.MISSING);
    }
}
