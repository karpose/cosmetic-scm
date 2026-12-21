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

    /** 有生效的停产召回就拒绝：action 写“下生产单”“发料”这类动作。 */
    public static void requireNone(RecallRepository recalls, Long itemId, String itemName, String action) {
        activeFor(recalls, itemId).ifPresent(r -> {
            throw new BizException(itemName + " 正在召回（" + r.getRecallNo() + "），已停止生产，不能" + action
                    + "。质量安全负责人评估后可以在“投诉与召回 → 召回”里签批解除停产");
        });
    }
}
