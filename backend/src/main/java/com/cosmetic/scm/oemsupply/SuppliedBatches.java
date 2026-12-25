package com.cosmetic.scm.oemsupply;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.production.MfgIssue;
import com.cosmetic.scm.production.MfgIssueRepository;
import com.cosmetic.scm.production.MfgOrder;

/**
 * 委托单已经发给受托厂的品牌供料批次（首次发料加补料，减余料退库，净发料大于 0 的）。
 * 供料验收结果页、代工厂门户、总览和 GMP 自查共用，只依赖仓库接口（服务之间不互相注入）。
 */
public final class SuppliedBatches {

    /** 发给一家受托厂的一个批次，以及用到它的委托单（按单号顺序）。 */
    public record Sent(Long factoryId, Long batchId, Long itemId, BigDecimal qty, List<MfgOrder> orders) {
    }

    private SuppliedBatches() {
    }

    public static List<Sent> of(Collection<MfgOrder> orders, MfgIssueRepository issues) {
        Map<Long, MfgOrder> oem = orders.stream()
                .filter(m -> m.getMoType() == MoType.OEM && (m.getStatus() == MoStatus.ISSUED || m.getStatus() == MoStatus.COMPLETED))
                .sorted(Comparator.comparing(MfgOrder::getId)).collect(Collectors.toMap(MfgOrder::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        if (oem.isEmpty()) {
            return List.of();
        }
        // 先按“委托单 + 批次”合计净发料：退完的那张单不算用过这批
        Map<String, List<MfgIssue>> byOrderBatch = issues.findByMoIdIn(oem.keySet()).stream()
                // 发去返工的成品不是物料，没有物料验收结果
                .filter(i -> !MfgIssueRepository.consumed(i) && !i.getItemId().equals(oem.get(i.getMoId()).getFgItemId()))
                .sorted(Comparator.comparing(MfgIssue::getMoId).thenComparing(MfgIssue::getId))
                .collect(Collectors.groupingBy(i -> i.getMoId() + ":" + i.getBatchId(), LinkedHashMap::new, Collectors.toList()));
        Map<String, Sent> out = new LinkedHashMap<>();
        for (List<MfgIssue> list : byOrderBatch.values()) {
            BigDecimal net = list.stream().map(MfgIssue::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (net.signum() <= 0) {
                continue;
            }
            MfgIssue first = list.get(0);
            MfgOrder mo = oem.get(first.getMoId());
            out.merge(key(mo.getFactoryId(), first.getBatchId()),
                    new Sent(mo.getFactoryId(), first.getBatchId(), first.getItemId(), net, new ArrayList<>(List.of(mo))), (a, b) -> {
                        a.orders().addAll(b.orders());
                        return new Sent(a.factoryId(), a.batchId(), a.itemId(), a.qty().add(b.qty()), a.orders());
                    });
        }
        return List.copyOf(out.values());
    }

    public static String key(Long factoryId, Long batchId) {
        return factoryId + ":" + batchId;
    }
}
