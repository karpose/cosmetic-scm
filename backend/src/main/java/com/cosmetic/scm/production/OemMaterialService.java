package com.cosmetic.scm.production;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MaterialCountStatus;
import com.cosmetic.scm.domain.OemChangeStatus;
import com.cosmetic.scm.domain.rules.ConsignmentRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.StockTxn;
import com.cosmetic.scm.inventory.StockTxnRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.oemsupervision.OemChange;
import com.cosmetic.scm.oemsupervision.OemChangeRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 受托厂手里的物料：料账、待签收、待对账、停止委托后的清点。只读，页面、门户和总览待办共用；
 * 签收、对账、余料处理分别在 {@link OemReceiptService}、{@link OemCountService}、{@link OemDisposalService}。
 */
@Service
@RequiredArgsConstructor
public class OemMaterialService {

    private final ConsignmentStock consignment;
    private final OemReceiptService receipts;
    private final OemCountService counts;
    private final OemDisposalService disposals;
    private final OemMaterialCountRepository countRepo;
    private final StockTxnRepository txns;
    private final BatchRepository batches;
    private final OemChangeRepository oemChanges;
    private final MasterLookup lookup;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** 发料后超过这么多天没签收的进总览。默认值要质量部确认。 */
    @Value("${scm.oem.receipt-grace-days:3}")
    private int receiptGraceDays;

    /** 寄存物料多久对一次账。默认值要质量部确认。 */
    @Value("${scm.oem.material-count-interval-months:3}")
    private int countIntervalMonths;

    /** 门户料账的一行。内部页面的料账带金额，用 ProductionService.oemConsignment。 */
    public record LedgerRow(Long warehouseId, String warehouseName, Long factoryId, String factoryName, Long batchId, String batchNo, String extBatchNo,
                            String itemCode, String itemName, String itemTypeLabel, String unit, BigDecimal qty, BigDecimal held, BigDecimal free,
                            List<String> moNos, LocalDate expDate, BatchStatus status, String statusLabel, boolean expired, boolean artworkOutdated,
                            boolean reusable) {
    }

    /** 一个寄存仓的对账情况：nextCountOn 为空表示没有料、不用对。 */
    public record SiteView(Long warehouseId, String warehouseName, Long factoryId, String factoryName, int batchCount, long freeCount,
                           LocalDate lastCountOn, LocalDate nextCountOn, boolean countDue, boolean countPending, String stoppedBy) {
    }

    public record MoveView(LocalDateTime createdAt, String batchNo, String itemName, String unit, BigDecimal qtyDelta, String typeLabel, String refNo) {
    }

    public record Overview(List<SiteView> sites, List<OemReceiptService.Waiting> waiting, List<OemReceiptService.ReceiptView> receipts,
                           List<OemCountService.CountView> counts, List<OemDisposalService.DisposalView> disposals, int receiptGraceDays, int countIntervalMonths) {
    }

    public record PortalView(List<SiteView> sites, List<LedgerRow> ledger, List<OemReceiptService.Waiting> waiting, List<OemReceiptService.ReceiptView> receipts,
                             List<OemCountService.CountView> counts, List<MoveView> moves) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        // 没处理的差异可能不在最近 300 条里，要补上
        List<OemReceiptService.ReceiptView> signed = new ArrayList<>(receipts.openProblems());
        Set<Long> open = signed.stream().map(OemReceiptService.ReceiptView::id).collect(Collectors.toSet());
        receipts.recent().stream().filter(r -> !open.contains(r.id())).forEach(signed::add);
        return new Overview(sites(), receipts.waiting(null), signed, counts.recent(), disposals.recent(),
                receiptGraceDays, countIntervalMonths);
    }

    /** 门户：只有本厂寄存仓和本厂委托单的。 */
    @Transactional(readOnly = true)
    public PortalView mine() {
        Long factoryId = currentUser.portalPartnerId();
        List<Warehouse> whs = consignment.warehouses().stream().filter(w -> factoryId.equals(w.getPartnerId())).toList();
        List<ConsignmentStock.Line> lines = consignment.of(whs);
        return new PortalView(sites(whs, lines).stream().map(s -> new SiteView(s.warehouseId(), s.warehouseName(), s.factoryId(), s.factoryName(), s.batchCount(),
                s.freeCount(), s.lastCountOn(), s.nextCountOn(), s.countDue(), s.countPending(), null)).toList(),
                ledger(lines), receipts.waiting(factoryId), receipts.recentOf(factoryId), counts.recentOf(factoryId), moves(whs));
    }

    // ---------- 总览待办 ----------

    /** 发料后超过宽限天数还没签收的。 */
    @Transactional(readOnly = true)
    public List<OemReceiptService.Waiting> overdueReceipts() {
        LocalDate limit = time.today().minusDays(receiptGraceDays);
        return receipts.waiting(null).stream().filter(w -> w.sentOn() != null && w.sentOn().isBefore(limit)).toList();
    }

    @Transactional(readOnly = true)
    public List<SiteView> sites() {
        return sites(consignment.warehouses(), consignment.all());
    }

    // ---------- 内部 ----------

    private List<SiteView> sites(List<Warehouse> whs, List<ConsignmentStock.Line> lines) {
        if (whs.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ConsignmentStock.Line>> byWh = lines.stream().collect(Collectors.groupingBy(ConsignmentStock.Line::warehouseId));
        Map<Long, LocalDate> last = new HashMap<>();
        countRepo.lastCounts().forEach(c -> last.put(c.getWarehouseId(), c.getCountedOn()));
        Set<Long> pending = countRepo.findByStatusOrderById(MaterialCountStatus.PENDING).stream().map(OemMaterialCount::getWarehouseId).collect(Collectors.toSet());
        Map<Long, LocalDate> arrived = new HashMap<>();
        if (!lines.isEmpty()) {
            Set<String> here = lines.stream().map(l -> l.warehouseId() + "/" + l.batch().getId()).collect(Collectors.toSet());
            txns.firstIn(byWh.keySet(), lines.stream().map(l -> l.batch().getId()).distinct().toList()).stream()
                    .filter(f -> here.contains(f.getWarehouseId() + "/" + f.getBatchId()))
                    .forEach(f -> arrived.merge(f.getWarehouseId(), f.getFirstAt().toLocalDate(), (a, b) -> a.isBefore(b) ? a : b));
        }
        Map<Long, OemChange> stopped = oemChanges.findByStatusOrderById(OemChangeStatus.STOPPED).stream()
                .collect(Collectors.toMap(OemChange::getFactoryId, Function.identity(), (a, b) -> a));
        Map<Long, Partner> pm = lookup.partnerMap();
        LocalDate today = time.today();
        return whs.stream().map(w -> {
            List<ConsignmentStock.Line> mine = byWh.getOrDefault(w.getId(), List.of());
            LocalDate next = mine.isEmpty() ? null : ConsignmentRule.nextCount(last.get(w.getId()), arrived.get(w.getId()), countIntervalMonths);
            boolean isPending = pending.contains(w.getId());
            OemChange stop = stopped.get(w.getPartnerId());
            return new SiteView(w.getId(), w.getName(), w.getPartnerId(), pm.get(w.getPartnerId()).getName(), mine.size(),
                    mine.stream().filter(l -> l.free().signum() > 0).count(), last.get(w.getId()), next,
                    next != null && !isPending && !next.isAfter(today), isPending, stop == null ? null : stop.getChangeNo());
        }).toList();
    }

    private List<LedgerRow> ledger(List<ConsignmentStock.Line> lines) {
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, Warehouse> wm = lookup.warehouseMap();
        return lines.stream().map(l -> {
            Batch b = l.batch();
            Item i = l.item();
            return new LedgerRow(l.warehouseId(), wm.get(l.warehouseId()).getName(), l.factoryId(), pm.get(l.factoryId()).getName(), b.getId(), b.getBatchNo(),
                    b.getExtBatchNo(), i.getCode(), i.getName(), i.getItemType().getLabel(), i.getUnit(), l.qty(), l.held(),
                    l.free(), l.moNos(), b.getExpDate(), b.getStatus(), b.getStatus().getLabel(), l.expired(), l.artworkOutdated(), l.reusable());
        }).toList();
    }

    /** 本厂寄存仓最近的出入。只有原料和包材。 */
    private List<MoveView> moves(List<Warehouse> whs) {
        if (whs.isEmpty()) {
            return List.of();
        }
        List<StockTxn> list = txns.findTop300ByWarehouseIdInOrderByIdDesc(whs.stream().map(Warehouse::getId).toList());
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(StockTxn::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Item> im = lookup.itemMap();
        return list.stream().filter(t -> im.get(bm.get(t.getBatchId()).getItemId()).getItemType() != ItemType.FG).map(t -> {
            Batch b = bm.get(t.getBatchId());
            Item i = im.get(b.getItemId());
            return new MoveView(t.getCreatedAt(), b.getBatchNo(), i.getName(), i.getUnit(), t.getQtyDelta(), t.getTxnType().getLabel(), t.getRefNo());
        }).toList();
    }
}
