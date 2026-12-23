package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FilingType;
import com.cosmetic.scm.domain.rules.FilingNumber;
import com.cosmetic.scm.domain.rules.RegistrationRule;
import com.cosmetic.scm.domain.rules.RegistrationRule.Filed;
import com.cosmetic.scm.domain.rules.RegistrationRule.State;
import com.cosmetic.scm.master.Item;

/**
 * 成品现在有没有完成注册、备案，下生产单、首次发料和投产准备共用。
 * 静态方法只依赖仓库接口，不注入备案服务（跨模块规则见 CLAUDE.md）。
 */
public final class ProductRegistrations {

    private static final Set<FilingStatus> RELEVANT = EnumSet.complementOf(EnumSet.of(FilingStatus.WITHDRAWN));

    private ProductRegistrations() {
    }

    public record Status(State state, Filed filed) {
    }

    public static Map<Long, Status> of(ProductFilingRepository filings, Collection<Long> fgItemIds, LocalDate today) {
        if (fgItemIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<ProductFiling>> byFg = filings.findByFgItemIdInAndStatusIn(fgItemIds, RELEVANT).stream()
                .collect(Collectors.groupingBy(ProductFiling::getFgItemId));
        Map<Long, Status> out = new HashMap<>();
        for (Long id : fgItemIds) {
            List<ProductFiling> mine = byFg.getOrDefault(id, List.of());
            // 和上市放行一样只看最新一条已完成的记录：注册证延续后，旧证的到期日不再有效
            Filed filed = mine.stream().filter(f -> f.getStatus() == FilingStatus.FILED).max(java.util.Comparator.comparing(ProductFiling::getId))
                    .map(f -> new Filed(special(f), f.getFilingNo(), f.getExpiryDate())).orElse(null);
            boolean openSpecial = mine.stream().anyMatch(f -> f.getStatus() != FilingStatus.FILED && f.getFilingType() == FilingType.SPECIAL);
            out.put(id, new Status(RegistrationRule.state(filed, openSpecial, today), filed));
        }
        return out;
    }

    /** 特殊化妆品没有有效的注册证就拒绝：action 写“下生产单”“发料”。 */
    public static void requireProducible(ProductFilingRepository filings, Item fg, LocalDate today, String action) {
        Status s = of(filings, List.of(fg.getId()), today).get(fg.getId());
        if (s.state().blocksProduction()) {
            throw new BizException(problem(fg, s) + "，不能" + action + "（《化妆品监督管理条例》第十七条：特殊化妆品经注册后方可生产）。"
                    + "请在“配方与备案 → 备案登记”完成注册后再操作");
        }
    }

    /** 一句话说明现在的情况，OK 时返回编号。 */
    public static String problem(Item fg, Status s) {
        return switch (s.state()) {
            case OK -> s.filed().filingNo();
            case NOT_FILED -> fg.getName() + " 还没有完成备案或注册";
            case SPECIAL_PENDING -> fg.getName() + " 是特殊化妆品，注册还没有完成";
            case SPECIAL_EXPIRED -> fg.getName() + " 的注册证 " + s.filed().filingNo() + " 已于 " + s.filed().expiry() + " 到期";
        };
    }

    /** 主数据里直接录入的编号，记录上的类型统一是普通化妆品，要再看编号本身。 */
    private static boolean special(ProductFiling f) {
        return f.getFilingType() == FilingType.SPECIAL || FilingNumber.isSpecial(f.getFilingNo());
    }
}
