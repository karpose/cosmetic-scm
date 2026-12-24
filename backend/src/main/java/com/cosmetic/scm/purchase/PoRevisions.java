package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;

import org.springframework.stereotype.Component;

/** 采购单变更的文字说明，只读。不写价格，审计和供应商都能看。 */
@Component
@RequiredArgsConstructor
public class PoRevisions {

    private final PoChangeRepository changes;
    private final PoChangeLineRepository changeLines;
    private final MasterLookup lookup;

    /** 给供应商看的：每一版改了什么。不含变更原因。 */
    public Map<Long, List<String>> texts(Collection<Long> poIds) {
        List<PoChange> applied = changes.findByPoIdInAndStatusOrderById(poIds, PoChangeStatus.APPLIED).stream()
                .filter(c -> c.getRevisionNo() != null && c.getRevisionNo() > 1).toList();
        Map<Long, List<PoChangeLine>> byChange = linesOf(applied);
        Map<Long, List<String>> out = new HashMap<>();
        for (PoChange c : applied) {
            LocalDateTime at = c.getDecidedAt() != null ? c.getDecidedAt() : c.getRequestedAt();
            out.computeIfAbsent(c.getPoId(), k -> new ArrayList<>()).add("第 " + c.getRevisionNo() + " 版（" + at.toLocalDate() + "）："
                    + describe(byChange.getOrDefault(c.getId(), List.of())));
        }
        return out;
    }

    Map<Long, List<PoChangeLine>> linesOf(List<PoChange> list) {
        return list.isEmpty() ? Map.of() : changeLines.findByChangeIdInOrderById(list.stream().map(PoChange::getId).toList()).stream()
                .collect(Collectors.groupingBy(PoChangeLine::getChangeId));
    }

    String describe(List<PoChangeLine> wanted) {
        return wanted.stream().map(l -> {
            Item i = lookup.item(l.getItemId());
            if (l.getPoLineId() == null) {
                return "加 " + i.getName() + " " + plain(l.getQty()) + " " + i.getUnit();
            }
            return i.getName() + " " + plain(l.getOldQty()) + " 改为 " + plain(l.getQty()) + " " + i.getUnit();
        }).collect(Collectors.joining("；"));
    }

    static String plain(BigDecimal v) {
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }
}
