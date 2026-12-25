package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ArtworkStatus;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.ConsignmentRule;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.master.WarehouseRepository;
import com.cosmetic.scm.plm.LabelArtwork;
import com.cosmetic.scm.plm.LabelArtworkRepository;

import org.springframework.stereotype.Component;

/**
 * 各受托厂寄存仓里的原料和包材：每批多少、记在哪些没完工的委托单上、多少是余料。
 * 门户料账、受托厂物料页、齐套预检、总览待办和自查第 10 项共用。只读，只依赖仓库接口；存在寄存仓的成品不算。
 */
@Component
@RequiredArgsConstructor
public class ConsignmentStock {

    private final WarehouseRepository warehouses;
    private final StockRepository stocks;
    private final BatchRepository batches;
    private final ItemRepository items;
    private final MfgIssueRepository issues;
    private final LabelArtworkRepository artworks;
    private final TimeProvider time;

    /**
     * qty 是账面数量，held 是没完工委托单占用的，free 是余料。
     * artworkOutdated：印刷包材按旧版设计稿印的，现行设计稿已经换版。
     */
    public record Line(Long warehouseId, Long factoryId, Batch batch, Item item, BigDecimal qty, BigDecimal held, BigDecimal free,
                       List<String> moNos, boolean expired, boolean artworkOutdated) {

        /** 能直接给下一张单用的。 */
        public boolean reusable() {
            return free.signum() > 0 && !expired && batch.getStatus() == BatchStatus.RELEASED;
        }
    }

    /** 全部受托厂的寄存仓。没有绑定受托厂的不算。 */
    public List<Warehouse> warehouses() {
        return warehouses.findByKind(WarehouseKind.OEM).stream().filter(w -> w.getPartnerId() != null)
                .sorted(Comparator.comparing(Warehouse::getId)).toList();
    }

    public List<Line> all() {
        return of(warehouses());
    }

    public List<Line> ofFactory(Long factoryId) {
        return of(warehouses().stream().filter(w -> w.getPartnerId().equals(factoryId)).toList());
    }

    public List<Line> of(Collection<Warehouse> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Warehouse> wm = list.stream().collect(Collectors.toMap(Warehouse::getId, Function.identity()));
        List<Stock> rows = stocks.findByWarehouseIdInAndQtyGreaterThan(wm.keySet(), BigDecimal.ZERO);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batches.findAllById(rows.stream().map(Stock::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Item> im = items.findAllById(rows.stream().map(Stock::getItemId).distinct().toList()).stream()
                .collect(Collectors.toMap(Item::getId, Function.identity()));
        Map<String, List<MfgIssueRepository.HeldRow>> held = issues.heldIn(wm.keySet()).stream()
                .collect(Collectors.groupingBy(h -> h.getWarehouseId() + "/" + h.getBatchId()));
        Map<Long, Long> currentArtwork = new HashMap<>();
        List<Long> printed = bm.values().stream().filter(b -> b.getArtworkId() != null).map(Batch::getItemId).distinct().toList();
        if (!printed.isEmpty()) {
            for (LabelArtwork a : artworks.findByPkItemIdInAndStatus(printed, ArtworkStatus.APPROVED)) {
                currentArtwork.merge(a.getPkItemId(), a.getId(), Math::max);
            }
        }
        LocalDate today = time.today();
        List<Line> out = new ArrayList<>();
        for (Stock s : rows) {
            Item i = im.get(s.getItemId());
            if (i.getItemType() == ItemType.FG) {
                continue;
            }
            Batch b = bm.get(s.getBatchId());
            List<MfgIssueRepository.HeldRow> h = held.getOrDefault(s.getWarehouseId() + "/" + b.getId(), List.of());
            BigDecimal heldQty = h.stream().map(MfgIssueRepository.Held::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
            Long current = currentArtwork.get(i.getId());
            out.add(new Line(s.getWarehouseId(), wm.get(s.getWarehouseId()).getPartnerId(), b, i, s.getQty(), heldQty, ConsignmentRule.free(s.getQty(), heldQty),
                    h.stream().map(MfgIssueRepository.Held::getMoNo).toList(), ShelfLife.isExpired(b.getExpDate(), today),
                    b.getArtworkId() != null && current != null && !current.equals(b.getArtworkId())));
        }
        out.sort(Comparator.comparing(Line::warehouseId).thenComparing((Line l) -> l.item().getCode()).thenComparing(l -> l.batch().getBatchNo()));
        return out;
    }
}
