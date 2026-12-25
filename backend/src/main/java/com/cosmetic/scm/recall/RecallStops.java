package com.cosmetic.scm.recall;

import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.common.BizException;

/**
 * 召回停止生产（GMP 第六十三条第一款“立即停止生产”，检查要点第 24 项）的判断，生产单和受托厂门户共用。
 * 静态方法只依赖仓库接口，不注入召回服务（跨模块规则见 CLAUDE.md）。
 */
public final class RecallStops {

    private RecallStops() {
    }

    /** 这个成品正在生效的停产召回（最早发起的一个）。 */
    public static Optional<Recall> activeFor(RecallRepository recalls, Long itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        return recalls.findActiveStops(List.of(itemId)).stream().findFirst();
    }

    /** 召回的成品和这张单有没有关系：只配制料体的单子，同一产品任何一个规格召回停产都算。 */
    public static boolean affects(com.cosmetic.scm.master.Item recalled, com.cosmetic.scm.production.MfgOrder mo) {
        return mo.bulk() ? recalled.productItemId().equals(mo.getProductId()) : recalled.getId().equals(mo.getFgItemId());
    }

    /** 和这张单有关的停产召回。 */
    public static List<Recall> activeFor(RecallRepository recalls, java.util.Map<Long, com.cosmetic.scm.master.Item> items, com.cosmetic.scm.production.MfgOrder mo) {
        return recalls.findAllActiveStops().stream().filter(r -> affects(items.get(r.getItemId()), mo)).toList();
    }

    /** 这些成品召回后要停的、还没完成的生产单，含同一产品的料体配制单。 */
    public static List<com.cosmetic.scm.production.MfgOrder> openOrders(com.cosmetic.scm.production.MfgOrderRepository orders,
                                                                        java.util.Collection<com.cosmetic.scm.master.Item> recalled) {
        List<Long> products = recalled.stream().flatMap(i -> java.util.stream.Stream.of(i.getId(), i.productItemId())).distinct().toList();
        return products.isEmpty() ? List.of() : orders.findByProductIdInAndStatusInOrderByIdAsc(products,
                List.of(com.cosmetic.scm.domain.MoStatus.PLANNED, com.cosmetic.scm.domain.MoStatus.ISSUED)).stream()
                .filter(m -> recalled.stream().anyMatch(i -> affects(i, m))).toList();
    }

    /** 要查哪些成品的停产召回：做成品的只看它自己；做料体的（半成品）看所属产品的全部规格。 */
    public static List<Long> watched(com.cosmetic.scm.master.ItemRepository items, com.cosmetic.scm.master.Item made) {
        if (made.getBulkOfItemId() == null) {
            return List.of(made.getId());
        }
        List<Long> ids = new java.util.ArrayList<>(items.findSpecIds(made.getBulkOfItemId()));
        ids.add(made.getBulkOfItemId());
        return ids;
    }

    /** 生产单用：成品或料体。 */
    public static void requireNone(RecallRepository recalls, com.cosmetic.scm.master.ItemRepository items, com.cosmetic.scm.master.Item made, String action) {
        recalls.findActiveStops(watched(items, made)).stream().findFirst().ifPresent(r -> requireNone(recalls, r.getItemId(), items.findById(r.getItemId()).orElseThrow().getName(), action));
    }

    /** 有生效的停产召回就拒绝：action 写“下生产单”“发料”这类动作。 */
    public static void requireNone(RecallRepository recalls, Long itemId, String itemName, String action) {
        activeFor(recalls, itemId).ifPresent(r -> {
            throw new BizException(itemName + " 正在召回（" + r.getRecallNo() + "），已停止生产，不能" + action
                    + "。质量安全负责人评估后可以在“投诉与召回 → 召回”里签批解除停产");
        });
    }
}
