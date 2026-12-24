package com.cosmetic.scm.purchase;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.PoApprovalRule;
import com.cosmetic.scm.domain.rules.PoApprovalRule.Level;
import com.cosmetic.scm.domain.rules.PriceRaiseRule;
import com.cosmetic.scm.security.AppUser;

import org.springframework.stereotype.Component;

/** 采购单、改价和变更要不要审批、谁能审批。只读，按现在的采购规则算。 */
@Component
@RequiredArgsConstructor
class PoApprovals {

    private final PurchaseRuleRepository rules;
    private final PoPriceReferences references;

    static List<PoApprovalRule.Line> amounts(List<PoLine> lines) {
        return lines.stream().map(l -> new PoApprovalRule.Line(l.getQty(), l.getUnitPrice())).toList();
    }

    PurchaseRule rule() {
        return rules.current();
    }

    /**
     * 新采购单为什么要审批，空的不用审批。说明里不写金额，所有内部岗位都能看到。
     * awarded：询价定标生成的，定标人已经签批过单价，不再和协议价比。
     */
    List<String> reasons(PurchaseOrder po, List<PoLine> lines, boolean awarded) {
        PurchaseRule r = rule();
        List<PoApprovalRule.Line> amounts = amounts(lines);
        List<String> out = new ArrayList<>();
        switch (PoApprovalRule.byAmount(amounts, r.getApproveFrom(), r.getSeniorFrom())) {
            case SENIOR -> out.add("金额达到财务或管理员审批线");
            case PEER -> out.add("金额达到审批线");
            case NONE -> { }
        }
        if (r.getApproveFrom() != null && PoApprovalRule.unpriced(amounts)) {
            out.add("有物料没填单价，算不出金额");
        }
        if (!awarded && !PriceRaiseRule.withinFree(references.compare(po, lines), r.getRaiseFreeMode(), r.getRaiseFreeValue())) {
            out.add("单价高于定标价或协议价，超出免签额度");
        }
        return out;
    }

    /** 按金额要谁审批，至少是另一位有采购价格权限的人。 */
    Level level(PurchaseRule r, List<PoLine> lines) {
        return PoApprovalRule.byAmount(amounts(lines), r.getApproveFrom(), r.getSeniorFrom()) == Level.SENIOR ? Level.SENIOR : Level.PEER;
    }

    static void requireSigner(AppUser signer, Level level) {
        if (level == Level.SENIOR && !signer.getRoles().contains(Role.FINANCE) && !signer.getRoles().contains(Role.ADMIN)) {
            throw new BizException("金额达到财务或管理员审批线，请由财务或管理员审批");
        }
    }
}
