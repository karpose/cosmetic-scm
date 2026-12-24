package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    /** filingId：现行的那条注册备案，没有时为空。 */
    public record Status(State state, Filed filed, Long filingId) {
    }

    /**
     * 几条已完成的记录里哪一条是现行的：完成日期最晚的；同一天的看登记完成的先后。变更和延续可能同时在办，
     * 先登记的不一定先完成，不能只按编号大小判断。主数据带出来、还没补日期的算最早。
     */
    public static Optional<ProductFiling> current(Collection<ProductFiling> completed) {
        return completed.stream().filter(f -> f.getStatus() == FilingStatus.FILED).max(Comparator
                .comparing(ProductFiling::getFiledDate, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(ProductFiling::getCompletedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(ProductFiling::getId));
    }

    /** 其他规格返回主规格的情况。 */
    public static Map<Long, Status> of(ProductFilingRepository filings, Collection<Long> fgItemIds, LocalDate today) {
        if (fgItemIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> mains = mains(filings, fgItemIds);
        Set<Long> products = fgItemIds.stream().map(id -> mains.getOrDefault(id, id)).collect(Collectors.toSet());
        Map<Long, List<ProductFiling>> byFg = filings.findByFgItemIdInAndStatusIn(products, RELEVANT).stream()
                .collect(Collectors.groupingBy(ProductFiling::getFgItemId));
        Map<Long, Status> out = new HashMap<>();
        for (Long id : fgItemIds) {
            List<ProductFiling> mine = byFg.getOrDefault(mains.getOrDefault(id, id), List.of());
            // 和上市放行一样只看现行的那条：注册证延续后，旧证的到期日不再有效
            ProductFiling now = current(mine).orElse(null);
            Filed filed = now == null ? null : new Filed(isSpecial(now), now.getFilingNo(), now.getExpiryDate());
            boolean cancelled = mine.stream().anyMatch(f -> f.getStatus() == FilingStatus.CANCELLED);
            out.put(id, new Status(RegistrationRule.state(filed, open(mine, FilingType.SPECIAL), open(mine, FilingType.GENERAL), cancelled, today), filed,
                    now == null ? null : now.getId()));
        }
        return out;
    }

    /** 其他规格 → 主规格；不在结果里的就是自己。 */
    static Map<Long, Long> mains(ProductFilingRepository filings, Collection<Long> fgItemIds) {
        return fgItemIds.isEmpty() ? Map.of() : filings.findSpecs(fgItemIds).stream()
                .collect(Collectors.toMap(ProductFilingRepository.SpecOf::getId, ProductFilingRepository.SpecOf::getMainId));
    }

    private static boolean open(List<ProductFiling> mine, FilingType type) {
        return mine.stream().anyMatch(f -> f.getStatus().isOpen() && f.getFilingType() == type);
    }

    /** 特殊化妆品没有有效的注册证、注册备案已经注销的拒绝：action 写“下生产单”“发料”。 */
    public static void requireProducible(ProductFilingRepository filings, Item fg, LocalDate today, String action) {
        Status s = of(filings, List.of(fg.getId()), today).get(fg.getId());
        if (s.state() == State.CANCELLED) {
            throw new BizException(problem(fg, s) + "，不能" + action + "。要继续生产的，请先在“配方与备案 → 备案登记”重新办理");
        }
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
            case CANCELLED -> fg.getName() + " 的注册备案已经注销";
            case SPECIAL_PENDING -> fg.getName() + " 是特殊化妆品，注册还没有完成";
            case SPECIAL_EXPIRED -> fg.getName() + " 的注册证 " + s.filed().filingNo() + " 已于 " + s.filed().expiry() + " 到期";
        };
    }

    /** 主数据里直接录入的编号，记录上的类型统一是普通化妆品，要再看编号本身。 */
    static boolean isSpecial(ProductFiling f) {
        return f.getFilingType() == FilingType.SPECIAL || FilingNumber.isSpecial(f.getFilingNo());
    }
}
