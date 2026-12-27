package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ArtworkStatus;
import com.cosmetic.scm.domain.ConsistencyStatus;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.rules.ConsistencyRule;
import com.cosmetic.scm.domain.rules.ConsistencyRule.Basis;
import com.cosmetic.scm.domain.rules.ConsistencyRule.Reviewed;
import com.cosmetic.scm.domain.rules.ConsistencyRule.State;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 生产一致性审核的核对，只依赖仓库接口：审核页、总览、发料、GMP 自查共用。 */
@Component
@RequiredArgsConstructor
public class ConsistencyChecks {

    private final com.cosmetic.scm.common.PlmPolicies policies;

    static final Set<ConsistencyStatus> CONCLUDED = EnumSet.of(ConsistencyStatus.PASSED, ConsistencyStatus.FAILED);

    private final ConsistencyReviewRepository reviews;
    private final FormulaVersionRepository versions;
    private final ProductFilingRepository filings;
    private final LabelArtworkRepository artworks;
    private final MfgOrderRepository orders;
    private final TimeProvider time;

    @Value("${scm.compliance.consistency-review-interval-months:12}")
    private int intervalMonths;

    /** 打开后，没有有效审核的不能首次发料（默认只提醒）。 */
    @Value("${scm.compliance.require-consistency-review-for-issue:false}")
    private boolean requireForIssue;

    public record Pair(Long fgItemId, Long factoryId) {
    }

    /** last、dueOn 没审核过时为空；changes 是审核后变了的内容。 */
    public record Status(State state, ConsistencyReview last, LocalDate dueOn, List<String> changes) {
    }

    int intervalMonths() {
        return intervalMonths;
    }

    /** 成品现在的审核依据：生效配方、最近一次完成的注册备案、已批准的设计稿。 */
    Basis basis(Long fgItemId) {
        return bases(Set.of(fgItemId)).get(fgItemId);
    }

    private Map<Long, Basis> bases(Collection<Long> fgItemIds) {
        Map<Long, Long> formula = versions.findByFgItemIdInAndStatus(fgItemIds, FormulaStatus.EFFECTIVE).stream()
                .collect(Collectors.toMap(FormulaVersion::getFgItemId, FormulaVersion::getId, Math::max));
        Map<Long, Long> mains = ProductRegistrations.mains(filings, fgItemIds);
        Set<Long> products = fgItemIds.stream().map(id -> mains.getOrDefault(id, id)).collect(Collectors.toSet());
        Map<Long, Long> filing = filings.findByFgItemIdInAndStatus(products, FilingStatus.FILED).stream()
                .collect(Collectors.groupingBy(ProductFiling::getFgItemId, Collectors.collectingAndThen(Collectors.toList(), x -> ProductRegistrations.current(x).orElseThrow().getId())));
        Map<Long, Set<Long>> artwork = artworks.findByFgItemIdInAndStatus(fgItemIds, ArtworkStatus.APPROVED).stream()
                .collect(Collectors.groupingBy(LabelArtwork::getFgItemId, Collectors.mapping(LabelArtwork::getId, Collectors.toSet())));
        Map<Long, Basis> out = new HashMap<>();
        fgItemIds.forEach(id -> out.put(id, new Basis(formula.get(id), filing.get(mains.getOrDefault(id, id)), artwork.getOrDefault(id, Set.of()))));
        return out;
    }

    static Basis basisOf(ConsistencyReview r) {
        return new Basis(r.getFormulaVersionId(), r.getFilingId(), artworkIds(r));
    }

    static Set<Long> artworkIds(ConsistencyReview r) {
        return r.getArtworkIds() == null ? Set.of()
                : java.util.Arrays.stream(r.getArtworkIds().split(",")).map(Long::valueOf).collect(Collectors.toCollection(TreeSet::new));
    }

    /** 按“成品 × 生产方”返回现在的状态。 */
    public Map<Pair, Status> statuses(Collection<Pair> pairs) {
        if (pairs.isEmpty()) {
            return Map.of();
        }
        Set<Long> fgIds = pairs.stream().map(Pair::fgItemId).collect(Collectors.toSet());
        Map<Pair, ConsistencyReview> last = new HashMap<>();
        reviews.latestConcluded().forEach(r -> last.put(new Pair(r.getFgItemId(), r.getFactoryId()), r));
        Map<Long, Basis> current = bases(fgIds);
        Map<Pair, Status> out = new HashMap<>();
        for (Pair p : pairs) {
            out.put(p, status(last.get(p), current.get(p.fgItemId())));
        }
        return out;
    }

    private Status status(ConsistencyReview r, Basis current) {
        if (r == null) {
            return new Status(State.NONE, null, null, List.of());
        }
        LocalDate on = r.getReviewedAt().toLocalDate();
        boolean passed = r.getStatus() == ConsistencyStatus.PASSED;
        return new Status(ConsistencyRule.state(new Reviewed(passed, on, basisOf(r)), current, time.today(), intervalMonths), r,
                passed ? ConsistencyRule.due(on, intervalMonths) : null, passed ? ConsistencyRule.changes(basisOf(r), current) : List.of());
    }

    /**
     * 首次发料（开始生产）前核对。最近一次审核不一致的不能发料；没有有效审核的，开关打开时不能发料，默认只返回一句说明写进审计。
     */
    public String requireForIssue(Item fg, Partner factory, String moNo) {
        Pair pair = new Pair(fg.getId(), factory.getId());
        Status s = statuses(List.of(pair)).get(pair);
        String where = "请在“配方与备案 → 生产一致性审核”处理";
        if (s.state() == State.FAILED) {
            throw new BizException(fg.getName() + " 在 " + factory.getName() + " 的生产一致性审核 " + s.last().getReviewNo() + " 结论是不一致，" + moNo
                    + " 不能发料。纠正后重新审核，" + where);
        }
        if (!s.state().isUncovered()) {
            return "";
        }
        String what = s.state() == State.NONE ? "没有生产一致性审核" : "一致性审核后" + String.join("、", s.changes()) + "变了，还没有重新审核";
        if ((requireForIssue || policies.enabled("CONSISTENCY_REQUIRE_REVIEW"))) {
            throw new BizException("已开启“生产一致性审核通过后才能首次发料”，" + moNo + " 还不能发料：" + fg.getName() + " 在 " + factory.getName() + " " + what + "。" + where);
        }
        return "，" + what;
    }

    /**
     * 自查期间投产的委托单：投产前有没有审核过；期间结束时（最晚今天）有没有结论、是不是不一致、有没有超过回顾周期。
     */
    public List<String> problems(List<MfgOrder> list, Map<Long, Item> items, Map<Long, Partner> partners, LocalDateTime start, LocalDateTime end, LocalDate asOf) {
        Set<Pair> pairs = list.stream().filter(m -> m.getIssuedAt() != null && m.getIssuedAt().isBefore(end))
                .map(m -> new Pair(m.getProductId(), m.getFactoryId())).collect(Collectors.toSet());
        if (pairs.isEmpty()) {
            return List.of();
        }
        Map<Pair, List<ConsistencyReview>> done = reviews.findByFgItemIdInAndStatusIn(pairs.stream().map(Pair::fgItemId).collect(Collectors.toSet()), CONCLUDED).stream()
                .filter(r -> r.getReviewedAt().isBefore(end)).sorted(Comparator.comparing(ConsistencyReview::getId))
                .collect(Collectors.groupingBy(r -> new Pair(r.getFgItemId(), r.getFactoryId())));
        Map<Pair, LocalDateTime> first = new HashMap<>();
        orders.summarizeProduction().forEach(x -> first.put(new Pair(x.getFgItemId(), x.getFactoryId()), x.getFirstIssuedAt()));
        List<String> out = new ArrayList<>();
        for (Pair p : pairs) {
            String name = items.get(p.fgItemId()).getName() + " × " + partners.get(p.factoryId()).getName() + "：";
            List<ConsistencyReview> rs = done.getOrDefault(p, List.of());
            if (rs.isEmpty()) {
                out.add(name + "期间内有生产，没有生产一致性审核记录");
                continue;
            }
            LocalDateTime began = first.get(p);
            if (began != null && !began.isBefore(start) && began.isBefore(end)
                    && rs.stream().noneMatch(r -> r.getStatus() == ConsistencyStatus.PASSED && !r.getReviewedAt().isAfter(began))) {
                out.add(name + "首次投产（" + began.toLocalDate() + "）前没有审核通过的生产一致性审核");
            }
            ConsistencyReview last = rs.get(rs.size() - 1);
            if (last.getStatus() == ConsistencyStatus.FAILED) {
                out.add(name + last.getReviewNo() + " 审核不一致，还没有重新审核通过");
            } else if (asOf.isAfter(ConsistencyRule.due(last.getReviewedAt().toLocalDate(), intervalMonths))) {
                out.add(name + "上次一致性审核是 " + last.getReviewedAt().toLocalDate() + "，超过 " + intervalMonths + " 个月没有回顾");
            }
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }
}
