package com.cosmetic.scm.plm;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.ArtworkStatus;
import com.cosmetic.scm.domain.FormulaStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.LabelCheckItem;
import com.cosmetic.scm.domain.LabelCheckResult;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.rules.LabelMakerRule;
import com.cosmetic.scm.domain.rules.LabelMakerRule.Label;
import com.cosmetic.scm.domain.rules.LabelMakerRule.Maker;
import com.cosmetic.scm.domain.rules.LabelMakerRule.Status;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchGenealogy;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.GenealogyRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/**
 * 标签标注的生产企业和实际生产方的核对（检查要点附 2 第 14 项）。只依赖仓库接口，上市放行、总览共用。
 * 成品批次沿完工谱系找用到的包材批次和它放行时的设计稿版本；没有记下版本的（工厂代采、期初导入、设计稿批准前放行的）用现行设计稿代替并说明。
 */
@Component
@RequiredArgsConstructor
public class LabelChecks {

    private final LabelArtworkRepository artworks;
    private final LabelArtworkMakerRepository makers;
    private final LabelArtworkCheckRepository checks;
    private final GenealogyRepository genealogy;
    private final BatchRepository batches;
    private final ItemRepository items;
    private final PartnerRepository partners;
    private final MfgOrderRepository orders;
    private final FormulaVersionRepository versions;

    /** missing：用到的设计稿都审核过，但没有一个包材标注的必备内容，要看是不是标在没登记设计稿的包材上。 */
    public record Check(Status status, String description, List<String> details, List<String> missing, List<String> artworks, boolean blocking) {
    }

    /** 还没完工的生产单，成品现行设计稿没有标注这家生产方。 */
    public record OrderGap(String moNo, String fgName, String factoryName, String detail) {
    }

    /** 按批次返回，只有生产入库的批次有结果。 */
    public Map<Long, Check> forBatches(Collection<Batch> list) {
        List<Batch> made = list.stream().filter(b -> b.getSourceType() == SourceType.MO && b.getPartnerId() != null).toList();
        if (made.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<BatchGenealogy>> inputs = new HashMap<>();
        com.cosmetic.scm.inventory.Lineage.upstream(genealogy, made.stream().map(Batch::getId).toList()).forEach((id, up) -> inputs.put(id, nearest(up)));
        List<BatchGenealogy> lines = inputs.values().stream().flatMap(List::stream).toList();
        Set<Long> pkIds = items.findAllById(lines.stream().map(BatchGenealogy::getItemId).distinct().toList()).stream()
                .filter(i -> i.getItemType() == ItemType.PK).map(Item::getId).collect(Collectors.toSet());
        Map<Long, Long> recorded = new HashMap<>();
        batches.findAllById(lines.stream().filter(g -> pkIds.contains(g.getItemId())).map(BatchGenealogy::getParentBatchId).filter(Objects::nonNull).distinct().toList())
                .forEach(b -> recorded.put(b.getId(), b.getArtworkId()));
        Map<Long, LabelArtwork> byId = new HashMap<>();
        artworks.findAllById(recorded.values().stream().filter(Objects::nonNull).distinct().toList()).forEach(a -> byId.put(a.getId(), a));
        Map<Long, LabelArtwork> current = pkIds.isEmpty() ? Map.of() : artworks.findByPkItemIdInAndStatus(pkIds, ArtworkStatus.APPROVED).stream()
                .collect(Collectors.toMap(LabelArtwork::getPkItemId, a -> a, (x, y) -> x));
        List<LabelArtwork> all = new ArrayList<>(byId.values());
        all.addAll(current.values());
        Content content = load(all);
        Map<Long, Partner> factory = partners.findAllById(made.stream().map(Batch::getPartnerId).distinct().toList()).stream()
                .collect(Collectors.toMap(Partner::getId, p -> p));

        Map<Long, Check> out = new HashMap<>();
        for (Batch b : made) {
            // 同一版既有记录又有推断时按记录算；同一包材用了新旧两版的都核对
            Map<Long, Boolean> used = new LinkedHashMap<>();
            for (BatchGenealogy g : inputs.get(b.getId())) {
                if (!pkIds.contains(g.getItemId())) {
                    continue;
                }
                Long artworkId = g.getParentBatchId() == null ? null : recorded.get(g.getParentBatchId());
                if (artworkId != null) {
                    used.put(artworkId, false);
                } else if (current.containsKey(g.getItemId())) {
                    used.putIfAbsent(current.get(g.getItemId()).getId(), true);
                }
            }
            List<LabelArtwork> usedArtworks = used.keySet().stream().map(id -> byId.containsKey(id) ? byId.get(id) : content.byId().get(id)).toList();
            List<Label> labels = usedArtworks.stream().map(a -> label(a, used.get(a.getId()), content)).toList();
            LabelMakerRule.Result r = LabelMakerRule.check(maker(factory.get(b.getPartnerId())), labels);
            String text = r.status().getLabel() + (r.details().isEmpty() ? "" : "（" + String.join("；", r.details()) + "）");
            out.put(b.getId(), new Check(r.status(), text, r.details(), missing(usedArtworks, content), labels.stream().map(l -> l.ref() + (l.assumed() ? "（按现行版本）" : "")).toList(),
                    r.status() == Status.MISMATCH));
        }
        return out;
    }

    /** 返工的成品：返工时换过的包材按换上的算，没换的按原来那批用的。谱系从近到远，同一种物料只取最近的一批成品用的。 */
    private static List<BatchGenealogy> nearest(List<BatchGenealogy> upstream) {
        Map<Long, Long> from = new HashMap<>();
        return upstream.stream().filter(g -> from.computeIfAbsent(g.getItemId(), k -> g.getChildBatchId()).equals(g.getChildBatchId())).toList();
    }

    /** 没完工的生产单：现行设计稿标注了生产企业，却没有这张单的生产方。印刷和灌装之前就能看到。 */
    public List<OrderGap> openOrderGaps() {
        List<MfgOrder> open = orders.findByStatusIn(EnumSet.of(MoStatus.PLANNED, MoStatus.ISSUED));
        if (open.isEmpty()) {
            return List.of();
        }
        Set<Long> fgIds = open.stream().map(MfgOrder::getFgItemId).collect(Collectors.toSet());
        Set<Long> effective = versions.findByStatus(FormulaStatus.EFFECTIVE).stream().filter(v -> fgIds.contains(v.getFgItemId())).map(FormulaVersion::getId).collect(Collectors.toSet());
        // 配方变了要重新评审的另有提醒，这里只看和生效配方对应的
        List<LabelArtwork> list = artworks.findByFgItemIdInAndStatus(fgIds, ArtworkStatus.APPROVED).stream().filter(a -> effective.contains(a.getFormulaVersionId())).toList();
        if (list.isEmpty()) {
            return List.of();
        }
        Content content = load(list);
        Map<Long, List<LabelArtwork>> byFg = list.stream().collect(Collectors.groupingBy(LabelArtwork::getFgItemId));
        Map<Long, Partner> factory = partners.findAllById(open.stream().map(MfgOrder::getFactoryId).distinct().toList()).stream().collect(Collectors.toMap(Partner::getId, p -> p));
        Map<Long, String> fgNames = items.findAllById(fgIds).stream().collect(Collectors.toMap(Item::getId, Item::getName));
        List<OrderGap> out = new ArrayList<>();
        for (MfgOrder m : open) {
            Partner f = factory.get(m.getFactoryId());
            LabelMakerRule.Result r = LabelMakerRule.check(maker(f), byFg.getOrDefault(m.getFgItemId(), List.of()).stream().map(a -> label(a, false, content)).toList());
            if (r.status() == Status.MISMATCH || r.status() == Status.CHANGED) {
                out.add(new OrderGap(m.getMoNo(), fgNames.get(m.getFgItemId()), f.getName(), String.join("；", r.details())));
            }
        }
        return out;
    }

    /** 一批成品现在的设计稿，投产准备用：一次查好，再逐单和生产方核对。 */
    public CurrentArtworks current(Collection<Long> fgItemIds) {
        List<LabelArtwork> list = fgItemIds.isEmpty() ? List.of() : artworks.findByFgItemIdInAndStatus(fgItemIds, ArtworkStatus.APPROVED);
        Map<Long, Long> effective = list.isEmpty() ? Map.of() : versions.findByFgItemIdInAndStatus(fgItemIds, FormulaStatus.EFFECTIVE).stream()
                .collect(Collectors.toMap(FormulaVersion::getFgItemId, FormulaVersion::getId, Math::max));
        return new CurrentArtworks(list, effective, load(list));
    }

    public static final class CurrentArtworks {

        private final List<LabelArtwork> list;
        private final Map<Long, Long> effective;
        private final Content content;

        private CurrentArtworks(List<LabelArtwork> list, Map<Long, Long> effective, Content content) {
            this.list = list;
            this.effective = effective;
            this.content = content;
        }

        /** 配方变了、要重新评审的设计稿编号。 */
        public List<String> stale(Long fgItemId) {
            return list.stream().filter(a -> a.getFgItemId().equals(fgItemId) && !upToDate(a)).map(LabelArtwork::getArtworkNo).toList();
        }

        /** 和生效配方对应的设计稿有没有标注这家生产方。 */
        public LabelMakerRule.Result check(Long fgItemId, Partner factory) {
            return LabelMakerRule.check(maker(factory), list.stream().filter(a -> a.getFgItemId().equals(fgItemId) && upToDate(a)).map(a -> label(a, false, content)).toList());
        }

        private boolean upToDate(LabelArtwork a) {
            return a.getFormulaVersionId() != null && a.getFormulaVersionId().equals(effective.get(a.getFgItemId()));
        }
    }

    /** 一个成品的现行设计稿和指定生产方的核对，生产一致性审核时参考。 */
    public LabelMakerRule.Result forFactory(Long fgItemId, Partner factory) {
        List<LabelArtwork> list = artworks.findByFgItemIdInAndStatus(Set.of(fgItemId), ArtworkStatus.APPROVED);
        Content content = load(list);
        return LabelMakerRule.check(maker(factory), list.stream().map(a -> label(a, false, content)).toList());
    }

    private record Content(Map<Long, LabelArtwork> byId, Map<Long, List<LabelArtworkMaker>> makers, Map<Long, List<LabelArtworkCheck>> checks) {
    }

    private Content load(List<LabelArtwork> list) {
        Map<Long, LabelArtwork> byId = new HashMap<>();
        list.forEach(a -> byId.put(a.getId(), a));
        if (byId.isEmpty()) {
            return new Content(byId, Map.of(), Map.of());
        }
        return new Content(byId, makers.findByArtworkIdInOrderById(byId.keySet()).stream().collect(Collectors.groupingBy(LabelArtworkMaker::getArtworkId)),
                checks.findByArtworkIdInOrderById(byId.keySet()).stream().collect(Collectors.groupingBy(LabelArtworkCheck::getArtworkId)));
    }

    private static Label label(LabelArtwork a, boolean assumed, Content c) {
        return new Label(a.getArtworkNo() + " 第 " + a.getVersionNo() + " 版", assumed, a.getMakerMark(), c.makers().getOrDefault(a.getId(), List.of()).stream()
                .map(m -> new Maker(m.getPartnerId(), m.getName(), m.getAddress(), m.getLicenseNo())).toList());
    }

    private static Maker maker(Partner p) {
        return new Maker(p.getId(), p.getName(), p.getAddress(), p.getLicenseNo());
    }

    /** V71 以前批准的没有逐项结果，只要有一版这样的就说不准，不列。 */
    private static List<String> missing(List<LabelArtwork> used, Content c) {
        if (used.isEmpty() || used.stream().anyMatch(a -> !c.checks().containsKey(a.getId()))) {
            return List.of();
        }
        Set<LabelCheckItem> present = used.stream().flatMap(a -> c.checks().get(a.getId()).stream()).filter(x -> x.getResult() == LabelCheckResult.PASS)
                .map(LabelArtworkCheck::getItem).collect(Collectors.toCollection(() -> EnumSet.noneOf(LabelCheckItem.class)));
        return EnumSet.allOf(LabelCheckItem.class).stream().filter(i -> i.mustAppear() && !present.contains(i)).map(LabelCheckItem::getLabel).toList();
    }
}
