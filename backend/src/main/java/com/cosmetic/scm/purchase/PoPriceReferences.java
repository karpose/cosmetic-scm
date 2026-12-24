package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.domain.rules.PriceRaiseRule;
import com.cosmetic.scm.sourcing.RfqQuoteRepository;
import com.cosmetic.scm.sourcing.SupplierPriceRepository;

import org.springframework.stereotype.Component;

/** 采购单价的基准：有定标价的看定标价，没有的看下单日（变更时加的行看加的那天）有效的协议价。 */
@Component
@RequiredArgsConstructor
class PoPriceReferences {

    private final RfqQuoteRepository quotes;
    private final SupplierPriceRepository supplierPrices;

    /** 没有基准的两项都是 null。 */
    record Reference(BigDecimal price, String type) {
    }

    Map<Long, BigDecimal> awards(Long poId) {
        Map<Long, BigDecimal> out = new HashMap<>();
        quotes.awardedPrices(poId).forEach(row -> out.put((Long) row[0], (BigDecimal) row[1]));
        return out;
    }

    Reference of(PurchaseOrder po, PoLine line, Map<Long, BigDecimal> awards) {
        if (awards.containsKey(line.getItemId())) {
            return new Reference(awards.get(line.getItemId()), PoPriceChangeLine.AWARD);
        }
        LocalDate on = line.getAddedOn() != null ? line.getAddedOn() : po.getOrderDate();
        return supplierPrices.findBySupplierIdAndItemIdAndActiveTrueOrderByValidFromDescIdDesc(po.getSupplierId(), line.getItemId()).stream()
                .filter(p -> p.isEffectiveOn(on)).findFirst()
                .map(p -> new Reference(p.getUnitPrice(), PoPriceChangeLine.CONTRACT)).orElse(new Reference(null, null));
    }

    /** 整张单按现在的数量和单价对照基准。 */
    List<PriceRaiseRule.Line> compare(PurchaseOrder po, List<PoLine> lines) {
        Map<Long, BigDecimal> awards = awards(po.getId());
        return lines.stream().map(l -> new PriceRaiseRule.Line(l.getQty(), l.getUnitPrice(), of(po, l, awards).price())).toList();
    }
}
