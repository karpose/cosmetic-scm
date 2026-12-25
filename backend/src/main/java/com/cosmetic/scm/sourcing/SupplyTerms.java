package com.cosmetic.scm.sourcing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.domain.rules.OrderLot;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 查一批来源登记的采购周期、起订量和订货倍数。只读，只依赖仓库接口；补货建议、下采购单和下生产单共用。 */
@Component
@RequiredArgsConstructor
public class SupplyTerms {

    private final SupplyTermRepository terms;

    /** 有没有登记过周期；一条都没有时不用算备料周期。 */
    public boolean anyLead() {
        return terms.existsByLeadDaysNotNull();
    }

    public Lookup ofItems(Collection<Long> itemIds) {
        return new Lookup(itemIds.isEmpty() ? List.of() : terms.findByItemIdIn(itemIds));
    }

    public Lookup of(Long partnerId, Collection<Long> itemIds) {
        return new Lookup(itemIds.isEmpty() ? List.of() : terms.findByPartnerIdAndItemIdIn(partnerId, itemIds));
    }

    /** 一次取出的登记，之后的查找不再查库。 */
    public static final class Lookup {

        private final Map<String, SupplyTerm> bySource = new HashMap<>();
        private final Map<Long, List<SupplyTerm>> byItem = new HashMap<>();

        private Lookup(List<SupplyTerm> list) {
            for (SupplyTerm t : list) {
                bySource.put(t.getPartnerId() + ":" + t.getItemId(), t);
                byItem.computeIfAbsent(t.getItemId(), k -> new ArrayList<>()).add(t);
            }
        }

        /** 没登记时为 null。 */
        public SupplyTerm of(Long partnerId, Long itemId) {
            return bySource.get(partnerId + ":" + itemId);
        }

        public Integer lead(Long partnerId, Long itemId) {
            SupplyTerm t = of(partnerId, itemId);
            return t == null ? null : t.getLeadDays();
        }

        public OrderLot lot(Long partnerId, Long itemId) {
            SupplyTerm t = of(partnerId, itemId);
            return t == null ? OrderLot.ANY : t.lot();
        }

        public List<SupplyTerm> ofItem(Long itemId) {
            return byItem.getOrDefault(itemId, List.of());
        }

        /** 下单时的提醒：数量不合起订量或订货倍数的。没有问题时为空。 */
        public List<String> problems(Long partnerId, Long itemId, String name, BigDecimal qty, String unit) {
            return lot(partnerId, itemId).problems(qty, unit).stream().map(p -> name + " " + p).toList();
        }
    }

    /** 交期比登记的周期还早的提醒；没登记或来得及时为 null。 */
    public static String tooEarly(String label, LocalDate date, LocalDate today, Integer leadDays) {
        LocalDate earliest = leadDays == null ? null : today.plusDays(leadDays);
        return earliest == null || date == null || !date.isBefore(earliest) ? null
                : label + " " + date + " 早于按周期 " + leadDays + " 天算的 " + earliest;
    }
}
