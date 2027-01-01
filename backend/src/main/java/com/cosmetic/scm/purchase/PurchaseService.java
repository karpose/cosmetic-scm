package com.cosmetic.scm.purchase;

import com.cosmetic.scm.common.Qty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.ShipmentStatus;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.SupplierReturnStatus;
import com.cosmetic.scm.domain.TxnType;
import com.cosmetic.scm.domain.WarehouseKind;
import com.cosmetic.scm.domain.rules.OverReceiptRule;
import com.cosmetic.scm.domain.rules.ShelfLife;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.Warehouse;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.supplierreturn.SupplierReturn;
import com.cosmetic.scm.supplierreturn.SupplierReturnRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 采购与收货。只向合格名录内、资质有效的供应商下单；禁用原料不能采购；
 * 收货生成“待检”批次，检验放行前不能发料。
 */
@Service
@RequiredArgsConstructor
public class PurchaseService implements PurchaseOrderCreator {

    private final PurchaseOrderRepository orders;
    private final PoLineRepository lines;
    private final MasterLookup lookup;
    private final InventoryService inventory;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final PoShipmentRepository shipments;
    private final PoShipmentLineRepository shipmentLines;
    private final com.cosmetic.scm.attachment.AttachmentService attachmentService;
    private final com.cosmetic.scm.security.UserRepository users;
    private final com.cosmetic.scm.settlement.SupplierStatementLineRepository statementLines;
    private final com.cosmetic.scm.master.RegulatoryService regulatory;
    private final com.cosmetic.scm.sourcing.SupplierPriceService supplierPrices;
    private final com.cosmetic.scm.approvedlist.ApprovedSources approvedSources;
    private final com.cosmetic.scm.supplierfile.SupplierFiles supplierFiles;
    private final com.cosmetic.scm.sourcing.SupplyTerms supplyTerms;
    private final PoApprovals approvals;
    private final PoChangeRepository poChanges;
    private final PoPriceChangeRepository poPriceChanges;
    private final PurchaseRuleRepository rules;
    private final ReceiptCheckService receiptChecks;
    private final SupplierReturnRepository supplierReturns;
    private final RequestProgress requestProgress;

    /** makerName：要哪家企业生产的，选填；没填、名录里只有一家时用那一家。 */
    public record PoLineReq(@NotNull Long itemId, @NotNull @Positive @Qty BigDecimal qty,
                            @Positive(message = "单价要大于 0") @jakarta.validation.constraints.Digits(integer = 14, fraction = 4, message = "单价最多 14 位整数、4 位小数") BigDecimal unitPrice,
                            @jakarta.validation.constraints.DecimalMin(value = "0", message = "税率不能为负") @jakarta.validation.constraints.DecimalMax(value = "100", message = "税率不能超过 100") @jakarta.validation.constraints.Digits(integer = 3, fraction = 2, message = "税率最多 2 位小数") BigDecimal taxRate,
                            @Size(max = 100, message = "生产企业名称最多 100 字") String makerName) {
        public PoLineReq(Long itemId, BigDecimal qty) {
            this(itemId, qty, null, null, null);
        }

        public PoLineReq(Long itemId, BigDecimal qty, BigDecimal unitPrice, BigDecimal taxRate) {
            this(itemId, qty, unitPrice, taxRate, null);
        }
    }

    public record LinePriceReq(@NotNull Long poLineId,
                               @NotNull(message = "请填写单价") @Positive(message = "单价要大于 0") @jakarta.validation.constraints.Digits(integer = 14, fraction = 4, message = "单价最多 14 位整数、4 位小数") BigDecimal unitPrice,
                               @NotNull(message = "请填写税率") @jakarta.validation.constraints.DecimalMin(value = "0", message = "税率不能为负") @jakarta.validation.constraints.DecimalMax(value = "100", message = "税率不能超过 100") @jakarta.validation.constraints.Digits(integer = 3, fraction = 2, message = "税率最多 2 位小数") BigDecimal taxRate) {
    }

    /** reason：改已有单价时必填。 */
    public record SetPriceReq(@NotEmpty(message = "至少一行") @Valid List<LinePriceReq> lines, @Size(max = 300) String reason) {
    }

    public record CreatePoReq(@NotNull Long supplierId, @NotEmpty(message = "至少一行物料") @Valid List<PoLineReq> lines,
                              LocalDate expectedDate) {
        public CreatePoReq(Long supplierId, List<PoLineReq> lines) {
            this(supplierId, lines, null);
        }
    }

    /** makerName：包装标签上的生产企业。没填的收进待检，放行前由质量部门补登。check：来料验收，没填的放行前补登。 */
    public record ReceiveLineReq(@NotNull Long poLineId,
                                 @NotNull @Positive @Qty BigDecimal qty,
                                 @NotBlank(message = "请填写供应商批号") @Size(max = 60) String extBatchNo,
                                 LocalDate mfgDate,
                                 LocalDate expDate,
                                 @NotNull Long warehouseId,
                                 @Size(max = 100, message = "生产企业名称最多 100 字") String makerName,
                                 @Valid ReceiptCheckService.CheckReq check) {
        public ReceiveLineReq(Long poLineId, BigDecimal qty, String extBatchNo, LocalDate mfgDate, LocalDate expDate, Long warehouseId) {
            this(poLineId, qty, extBatchNo, mfgDate, expDate, warehouseId, null, null);
        }
    }

    /** max：这次最多能收多少；overPct：允许超收的百分比。 */
    public record ReceiptLimit(Long poLineId, BigDecimal max, BigDecimal overPct) {
    }

    /** shipmentId：按哪张送货通知收的货，选填。 */
    public record ReceiveReq(@NotEmpty(message = "没有收货行") @Valid List<ReceiveLineReq> lines, Long shipmentId) {
        public ReceiveReq(List<ReceiveLineReq> lines) {
            this(lines, null);
        }
    }

    public record CloseReq(@NotBlank(message = "请填写原因") @Size(max = 300) String reason) {
    }

    public record PoLineView(Long id, int lineNo, Long itemId, String itemCode, String itemName, String itemType,
                             String unit, Integer shelfMonths, BigDecimal qty, BigDecimal receivedQty,
                             BigDecimal remaining, BigDecimal unitPrice, BigDecimal taxRate, String makerName) {
    }

    /** requestNos：由哪些采购申请转来的。 */
    public record PoView(Long id, String poNo, Long supplierId, String supplierName, LocalDate orderDate,
                         PoStatus status, String statusLabel, String createdBy, LocalDateTime createdAt,
                         List<PoLineView> lines, String closeReason, String closedBy, LocalDateTime closedAt,
                         LocalDate expectedDate, LocalDate promisedDate, LocalDateTime supplierConfirmedAt,
                         LocalDateTime supplierRejectedAt, String supplierRejectedBy, String supplierRejectReason,
                         LocalDate lastReceivedOn, List<ShipmentView> shipments, boolean supplierHasPortal,
                         PoApproval approvalStatus, String approvalLabel, String approvalReason, String approvedBy,
                         LocalDateTime approvedAt, String approvalNote, int revisionNo, boolean changePending, List<String> requestNos) {
    }

    public record ShipmentLineView(Long id, Long poLineId, String itemCode, String itemName, String unit, BigDecimal qty,
                                   String extBatchNo, LocalDate mfgDate, LocalDate expDate, String coaNo, Long coaAttachmentId) {
    }

    public record ShipmentView(Long id, String shipmentNo, LocalDate shipDate, ShipmentStatus status, String statusLabel,
                               String note, String createdBy, LocalDateTime createdAt, List<ShipmentLineView> lines,
                               boolean receiptDisputed, ReceiptDisputeService.DisputeView receiptDispute) {
    }

    public record PoSummary(
            int totalCount, int openCount, int partialCount, int receivedCount, int closedOrCancelledCount,
            int overdueCount, int openShipmentsCount, int unresolvedDisputesCount, int unconfirmedPortalCount,
            int pendingApprovalCount, int rejectedPortalCount) {
    }

    public record ExpediteRow(Long poId, String poNo, Long supplierId, String supplierName, String supplierContact,
                              LocalDate orderDate, LocalDate dueDate, String dueSource, Long daysLeft,
                              String riskLevel, String riskLabel, String statusLabel,
                              Long itemId, String itemCode, String itemName, String unit,
                              BigDecimal qty, BigDecimal receivedQty, BigDecimal remainingQty,
                              int openShipmentCount, List<String> openShipmentNos, String expediteAction) {
    }

    @Transactional(readOnly = true)
    public PoSummary summary() {
        LocalDate today = time.today();
        Set<Long> withPortal = users.partnersWithAccounts();
        // 按状态分组计数，只把未完成的单子读出来（不整表读取）
        int total = 0, openCount = 0, partialCount = 0, receivedCount = 0, closedOrCancelled = 0;
        for (Object[] r : orders.countGroupByStatus()) {
            int n = ((Number) r[1]).intValue();
            total += n;
            if (r[0] == PoStatus.OPEN) {
                openCount += n;
            } else if (r[0] == PoStatus.PARTIAL) {
                partialCount += n;
            } else if (r[0] == PoStatus.RECEIVED) {
                receivedCount += n;
            } else {
                closedOrCancelled += n;
            }
        }
        int overdueCount = 0, unconfirmedPortal = 0, pendingApproval = 0, rejectedPortal = 0;
        for (PurchaseOrder po : orders.findByStatusIn(List.of(PoStatus.OPEN, PoStatus.PARTIAL))) {
            if (po.getApprovalStatus() == PoApproval.PENDING) {
                pendingApproval++;
                continue;
            }
            if (po.getSupplierRejectedAt() != null) {
                rejectedPortal++;
            }
            LocalDate due = po.getPromisedDate() != null ? po.getPromisedDate() : po.getExpectedDate();
            if (due != null && due.isBefore(today)) {
                overdueCount++;
            }
            if (withPortal.contains(po.getSupplierId()) && po.getSupplierConfirmedAt() == null && po.getSupplierRejectedAt() == null) {
                unconfirmedPortal++;
            }
        }
        int openShipments = (int) shipments.countByStatus(ShipmentStatus.OPEN);
        int unresolvedDisputes = (int) shipments.countByReceiptResolvedAtIsNullAndReceiptDisputedAtIsNotNull();
        return new PoSummary(
                total, openCount, partialCount, receivedCount, closedOrCancelled,
                overdueCount, openShipments, unresolvedDisputes, unconfirmedPortal, pendingApproval, rejectedPortal);
    }

    @Transactional(readOnly = true)
    public List<PoView> list() {
        return views(orders.findTop300ByOrderByIdDesc());
    }

    /** 全部采购单，导出用（页面列表只取最近 300 张）。 */
    @Transactional(readOnly = true)
    public List<PoView> listAll() {
        return views(orders.findAllByOrderByIdDesc());
    }

    /** 采购在途催货与交付逾期追踪看板：汇总所有未收齐采购行，按逾期/7天内到期/已发货待收/正常在途排序。 */
    @Transactional(readOnly = true)
    public List<ExpediteRow> expediteBoard() {
        List<PurchaseOrder> openPos = orders.findByStatusIn(List.of(PoStatus.OPEN, PoStatus.PARTIAL));
        if (openPos.isEmpty()) {
            return List.of();
        }
        LocalDate today = time.today();
        List<Long> poIds = openPos.stream().map(PurchaseOrder::getId).toList();
        Map<Long, List<PoLine>> byPo = lines.findByPoIdIn(poIds).stream()
                .collect(Collectors.groupingBy(PoLine::getPoId));
        Map<Long, List<PoShipment>> openShipMap = shipments.findByPoIdInOrderByIdDesc(poIds).stream()
                .filter(s -> s.getStatus() == ShipmentStatus.OPEN)
                .collect(Collectors.groupingBy(PoShipment::getPoId));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        List<ExpediteRow> out = new ArrayList<>();
        for (PurchaseOrder po : openPos) {
            Partner sup = pm.get(po.getSupplierId());
            LocalDate due = po.getPromisedDate() != null ? po.getPromisedDate() : po.getExpectedDate();
            String dueSrc = po.getPromisedDate() != null ? "供应商承诺" : po.getExpectedDate() != null ? "采购期望" : "未设交期";
            Long daysLeft = due == null ? null : java.time.temporal.ChronoUnit.DAYS.between(today, due);
            List<PoShipment> sh = openShipMap.getOrDefault(po.getId(), List.of());
            List<String> shNos = sh.stream().map(PoShipment::getShipmentNo).toList();
            String risk;
            String riskLabel;
            String action;
            if (po.getApprovalStatus() == PoApproval.PENDING) {
                risk = "APPROVAL";
                riskLabel = "待审批";
                action = "还没批准，供应商看不到这张单，请先联系审批人";
            } else if (po.getSupplierRejectedAt() != null) {
                risk = "REJECTED";
                riskLabel = "供应商已拒单";
                action = "供应商已拒单（" + po.getSupplierRejectReason() + "），请协商变更采购单或取消改单";
            } else if (daysLeft != null && daysLeft < 0) {
                risk = "OVERDUE";
                riskLabel = "已超期";
                action = !sh.isEmpty()
                        ? "已超期且供应商已发运，催促仓库核对收货"
                        : "已逾期 " + Math.abs(daysLeft) + " 天，立即催促供应商发货";
            } else if (!sh.isEmpty()) {
                risk = "IN_TRANSIT";
                riskLabel = "已发货待收";
                action = "供应商已发运（" + String.join("、", shNos) + "），安排仓库核对收货";
            } else if (daysLeft != null && daysLeft <= 7) {
                risk = "DUE_SOON";
                riskLabel = "7天内到期";
                action = "距交期 " + daysLeft + " 天，确认供应商排产与发运";
            } else {
                risk = "ON_TRACK";
                riskLabel = "正常在途";
                action = due == null ? "建议补充期望或承诺交期" : "按计划跟进交期";
            }
            for (PoLine l : byPo.getOrDefault(po.getId(), List.of())) {
                BigDecimal rem = l.remaining();
                if (rem.signum() <= 0) {
                    continue;
                }
                Item it = im.get(l.getItemId());
                out.add(new ExpediteRow(po.getId(), po.getPoNo(), po.getSupplierId(),
                        sup == null ? "-" : sup.getName(), sup == null ? null : sup.getContact(),
                        po.getOrderDate(), due, dueSrc, daysLeft, risk, riskLabel, po.getStatus().getLabel(),
                        l.getItemId(), it == null ? "-" : it.getCode(), it == null ? "-" : it.getName(),
                        it == null ? "" : it.getUnit(), l.getQty(), l.getReceivedQty(), rem,
                        sh.size(), shNos, action));
            }
        }
        out.sort(java.util.Comparator.comparingInt((ExpediteRow r) -> expediteOrder(r.riskLevel()))
                .thenComparing(r -> r.daysLeft() == null ? Long.MAX_VALUE : r.daysLeft())
                .thenComparing(ExpediteRow::poNo));
        return out;
    }

    private static int expediteOrder(String risk) {
        return switch (risk) {
            case "REJECTED" -> -1;
            case "OVERDUE" -> 0;
            case "DUE_SOON" -> 1;
            case "IN_TRANSIT" -> 2;
            case "APPROVAL" -> 3;
            default -> 4;
        };
    }

    List<PoView> views(List<PurchaseOrder> list) {
        Map<Long, List<PoLine>> byPo = list.isEmpty() ? Map.of()
                : lines.findByPoIdIn(list.stream().map(PurchaseOrder::getId).toList()).stream()
                .collect(Collectors.groupingBy(PoLine::getPoId));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, PoLine> lineMap = byPo.values().stream().flatMap(List::stream).collect(Collectors.toMap(PoLine::getId, l -> l));
        Map<Long, List<ShipmentView>> sm = shipmentViews(list.stream().map(PurchaseOrder::getId).toList(), lineMap, im, false);
        Set<Long> withPortal = users.partnersWithAccounts();
        Set<Long> changing = poChanges.findByStatusOrderById(PoChangeStatus.PENDING).stream().map(PoChange::getPoId).collect(Collectors.toSet());
        Map<Long, List<String>> requestNos = requestProgress.requestNos(list.stream().map(PurchaseOrder::getId).toList());
        return list.stream().map(po -> toView(po, byPo.getOrDefault(po.getId(), List.of()), im, pm, sm.getOrDefault(po.getId(), List.of()), withPortal, changing.contains(po.getId()),
                requestNos.getOrDefault(po.getId(), List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public PoView get(Long id) {
        PurchaseOrder po = orders.findById(id).orElseThrow(() -> BizException.notFound("采购单"));
        return toView(po, lines.findByPoIdOrderByLineNo(id), lookup.itemMap(), lookup.partnerMap());
    }

    @Override
    @Transactional
    public PoView create(CreatePoReq req) {
        return create(req, false);
    }

    /** 询价定标生成的采购单：定标人已经签批过单价，不再和协议价比；金额达到审批线的照样要审批。 */
    @Transactional
    public PoView createAwarded(CreatePoReq req) {
        return create(req, true);
    }

    private PoView create(CreatePoReq req, boolean awarded) {
        LocalDate today = time.today();
        Partner supplier = lookup.partner(req.supplierId());
        if (supplier.getKind() != PartnerKind.SUPPLIER) {
            throw new BizException(supplier.getName() + " 不是物料供应商");
        }
        if (req.expectedDate() != null && req.expectedDate().isBefore(today)) {
            throw new BizException("期望到货日不能早于今天");
        }
        requireSupplier(supplier);
        Set<Long> seen = new HashSet<>();
        for (PoLineReq l : req.lines()) {
            Item item = lookup.item(l.itemId());
            requireMaterial(item);
            if (!seen.add(l.itemId())) {
                throw new BizException(item.getName() + " 在同一采购单中重复，请合并为一行");
            }
        }
        var listed = approvedSources.ofSuppliers(List.of(supplier.getId()));
        List<String> reminders = new ArrayList<>(requireOrderable(supplier, req.lines(), listed));
        // 起订量、订货倍数按采购规则决定只提醒或强制拦住；没填期望到货日的按最长的周期算
        var terms = supplyTerms.of(supplier.getId(), seen);
        Integer lead = seen.stream().map(id -> terms.lead(supplier.getId(), id)).filter(java.util.Objects::nonNull).max(Integer::compare).orElse(null);
        List<String> lotProblems = new ArrayList<>();
        req.lines().forEach(l -> {
            Item item = lookup.item(l.itemId());
            lotProblems.addAll(terms.problems(supplier.getId(), item.getId(), item.getName(), l.qty(), item.getUnit()));
        });
        if (!lotProblems.isEmpty()) {
            if (rules.current().isEnforceSupplyTerm()) {
                throw new BizException(String.join("；", lotProblems) + "，按当前采购规则不能下单");
            }
            reminders.addAll(lotProblems);
        }
        LocalDate expected = req.expectedDate() != null || lead == null ? req.expectedDate() : today.plusDays(lead);
        String early = com.cosmetic.scm.sourcing.SupplyTerms.tooEarly("期望到货日", expected, today, lead);
        if (early != null) {
            reminders.add(early);
        }

        PurchaseOrder po = new PurchaseOrder();
        po.setPoNo(docNo.next("PO", today));
        po.setSupplierId(supplier.getId());
        po.setOrderDate(today);
        po.setStatus(PoStatus.OPEN);
        po.setCreatedBy(currentUser.usernameOrSystem());
        po.setCreatedAt(time.now());
        po.setExpectedDate(expected);
        orders.save(po);
        int no = 1;
        List<String> deviations = new ArrayList<>();
        List<PoLine> made = new ArrayList<>();
        for (PoLineReq l : req.lines()) {
            PoLine line = newLine(po, no++, l);
            lines.save(line);
            made.add(line);
            var contract = supplierPrices.effectivePrice(supplier.getId(), l.itemId(), today).orElse(null);
            if (contract != null && l.unitPrice() != null && l.unitPrice().compareTo(contract.getUnitPrice()) != 0) {
                Item item = lookup.item(l.itemId());
                deviations.add(item.getName() + " 协议价 " + plain(contract.getUnitPrice()) + "，下单价 " + plain(l.unitPrice()));
            }
        }
        List<String> approval = approvals.reasons(po, made, awarded);
        if (!approval.isEmpty()) {
            po.setApprovalStatus(PoApproval.PENDING);
            po.setApprovalReason(String.join("；", approval));
            orders.save(po);
        }
        audit.log("新建采购单", po.getPoNo(), supplier.getName() + "，" + req.lines().size() + " 行"
                + (approval.isEmpty() ? "" : "，待审批：" + po.getApprovalReason())
                + (reminders.isEmpty() ? "" : "。下单时提醒：" + String.join("；", reminders)));
        if (!deviations.isEmpty()) {
            audit.logMoney("采购单偏离协议价", po.getPoNo(), supplier.getName() + "：" + String.join("；", deviations));
        }
        return get(po.getId());
    }

    private void requireSupplier(Partner supplier) {
        if (!supplier.isQualified()) {
            throw new BizException(supplier.getName() + " 不在合格供应商名录内，不能下单");
        }
        if (supplier.licenseExpired(time.today())) {
            throw new BizException(supplier.getName() + " 的资质已于 " + supplier.getLicenseExpiry() + " 过期，不能下单");
        }
    }

    void requireMaterial(Item item) {
        if (item.getItemType() == ItemType.FG || item.getItemType() == ItemType.SF) {
            throw new BizException("采购单只能采购原料和包材，" + item.getName() + " 是" + item.getItemType().getLabel());
        }
        if (regulatory.isBanned(item)) {
            throw new BizException(item.getName() + " 为禁用原料，物料审查不通过，不能采购");
        }
        if (!item.isActive()) {
            throw new BizException(item.getName() + " 已停用");
        }
    }

    /** 加量、加行和审批前，按下单的规则再核对一遍供应商、物料和名录，返回只提醒的说明。 */
    List<String> requireOrderable(Long supplierId, List<PoLineReq> reqLines) {
        Partner supplier = lookup.partner(supplierId);
        requireSupplier(supplier);
        reqLines.forEach(l -> requireMaterial(lookup.item(l.itemId())));
        return requireOrderable(supplier, reqLines, approvedSources.ofSuppliers(List.of(supplierId)));
    }

    void requireStillOrderable(PurchaseOrder po, List<PoLine> own) {
        requireOrderable(po.getSupplierId(), own.stream().filter(l -> l.getQty().signum() > 0)
                .map(l -> new PoLineReq(l.getItemId(), l.getQty(), null, null, l.getMakerName())).toList());
    }

    /** 还没保存的采购行。单价和税率留空的取今天的协议价，生产企业留空、名录里只有一家时用那一家。 */
    PoLine newLine(PurchaseOrder po, int no, PoLineReq l) {
        PoLine line = new PoLine();
        line.setPoId(po.getId());
        line.setLineNo(no);
        line.setItemId(l.itemId());
        line.setQty(l.qty());
        line.setReceivedQty(BigDecimal.ZERO);
        line.setMakerName(approvedSources.ofSuppliers(List.of(po.getSupplierId())).makerFor(po.getSupplierId(), l.itemId(), l.makerName()));
        var contract = supplierPrices.effectivePrice(po.getSupplierId(), l.itemId(), time.today()).orElse(null);
        BigDecimal price = l.unitPrice() != null ? l.unitPrice() : contract == null ? null : contract.getUnitPrice();
        line.setUnitPrice(price);
        if (price != null) {
            line.setTaxRate(l.taxRate() != null ? l.taxRate()
                    : contract != null ? contract.getTaxRate() : lookup.partner(po.getSupplierId()).getDefaultTaxRate());
        }
        return line;
    }

    /** 核对合格物料供应商名录，返回只提醒的说明。移出名录的一律不能下单，其他没列入的看采购规则。 */
    private List<String> requireOrderable(Partner supplier, List<PoLineReq> reqLines, com.cosmetic.scm.approvedlist.ApprovedSources.Checker listed) {
        var files = supplierFiles.forOrder(supplier);
        if (!files.blocks().isEmpty()) {
            throw new BizException(String.join("；", files.blocks()) + "，不能下单。请在“供应商合同和证照”里登记");
        }
        boolean required = approvedSources.required();
        List<String> out = new ArrayList<>(files.warnings());
        for (PoLineReq l : reqLines) {
            var state = listed.order(supplier.getId(), l.itemId(), l.makerName());
            String text = listed.text(state, supplier.getName(), lookup.item(l.itemId()).getName(), supplier.getId(), l.itemId(), l.makerName());
            if (com.cosmetic.scm.domain.rules.ApprovedSourceRule.blocksOrder(state, required)) {
                throw new BizException(text + "，不能下单。请在“质量体系 → 合格名录”登记并由质量安全负责人签批");
            }
            if (text != null) {
                out.add(text);
            }
        }
        return out;
    }

    /** 结束采购单：没收过货的取消，收过一部分的关闭（余量不再收，也不再算在途）。 */
    @Transactional
    public PoView close(Long poId, CloseReq req) {
        PurchaseOrder po = orders.lockById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        if (po.getStatus() != PoStatus.OPEN && po.getStatus() != PoStatus.PARTIAL) {
            throw new BizException("采购单 " + po.getPoNo() + " 当前为" + po.getStatus().getLabel() + "，不能取消或关闭");
        }
        boolean partial = po.getStatus() == PoStatus.PARTIAL;
        po.setStatus(partial ? PoStatus.CLOSED : PoStatus.CANCELLED);
        po.setCloseReason(req.reason().trim());
        po.setClosedBy(currentUser.usernameOrSystem());
        po.setClosedAt(time.now());
        orders.save(po);
        // 单子结束了，没收的送货通知也作废，否则总览上一直显示待收货
        settleShipments(poId, ShipmentStatus.CANCELLED);
        for (PoChange c : poChanges.findByPoIdAndStatus(poId, PoChangeStatus.PENDING)) {
            c.setStatus(PoChangeStatus.REJECTED);
            c.setDecidedBy(po.getClosedBy());
            c.setDecidedAt(po.getClosedAt());
            c.setDecisionNote("采购单已" + (partial ? "关闭" : "取消"));
        }
        if (!partial) {
            for (PoPriceChange pc : poPriceChanges.findByPoIdAndStatus(poId, com.cosmetic.scm.domain.PriceChangeStatus.PENDING)) {
                pc.setStatus(com.cosmetic.scm.domain.PriceChangeStatus.REJECTED);
                pc.setDecidedBy(po.getClosedBy());
                pc.setDecidedAt(po.getClosedAt());
                pc.setDecisionNote("采购单已取消");
            }
        }
        audit.log(partial ? "关闭采购单" : "取消采购单", po.getPoNo(), lookup.partner(po.getSupplierId()).getName(), po.getCloseReason());
        return toView(po, lines.findByPoIdOrderByLineNo(poId), lookup.itemMap(), lookup.partnerMap());
    }

    /** 收货：每行生成一个待检批次并入库。返回新批号。 */
    @Transactional
    public List<String> receive(Long poId, ReceiveReq req) {
        PurchaseOrder po = orders.lockById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        if (po.getStatus() != PoStatus.OPEN && po.getStatus() != PoStatus.PARTIAL) {
            throw new BizException("采购单 " + po.getPoNo() + " 当前为" + po.getStatus().getLabel() + "，不能收货");
        }
        if (po.getApprovalStatus() == PoApproval.PENDING) {
            throw new BizException("采购单 " + po.getPoNo() + " 还没审批，批准后才能收货");
        }
        PoShipment shipment = lockShipmentForReceipt(po, req.shipmentId());
        Map<Long, PoShipmentLine> shipmentLineMap = new HashMap<>();
        if (shipment != null) {
            List<PoShipmentLine> sLines = shipmentLines.findByShipmentIdInOrderById(List.of(shipment.getId()));
            Set<Long> notifiedLines = sLines.stream().map(PoShipmentLine::getPoLineId).collect(Collectors.toSet());
            if (req.lines().stream().anyMatch(l -> !notifiedLines.contains(l.poLineId()))) {
                throw new BizException("只能按送货通知收货其中的物料，其他物料请另行收货");
            }
            sLines.forEach(sl -> shipmentLineMap.put(sl.getPoLineId(), sl));
        }
        LocalDate today = time.today();
        Map<Long, PoLine> lineMap = lines.findByPoIdOrderByLineNo(poId).stream()
                .collect(Collectors.toMap(PoLine::getId, l -> l));
        List<String> made = new ArrayList<>();
        List<Received> received = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<String> unchecked = new ArrayList<>();
        PurchaseRule rule = rules.current();
        var listed = approvedSources.ofSuppliers(List.of(po.getSupplierId()));
        for (ReceiveLineReq r : req.lines()) {
            PoLine line = lineMap.get(r.poLineId());
            if (line == null) {
                throw new BizException("收货行不属于采购单 " + po.getPoNo());
            }
            Item item = lookup.item(line.getItemId());
            BigDecimal overPct = rule.overReceiptPct(item.getItemType());
            BigDecimal max = OverReceiptRule.receivable(line.getQty(), line.getReceivedQty(), overPct);
            if (r.qty().compareTo(max) > 0) {
                throw new BizException(item.getName() + " 本次收货 " + plain(r.qty()) + " 超过未收数量 " + plain(line.remaining())
                        + (overPct.signum() > 0 ? "，允许超收 " + plain(overPct) + "%，最多能收 " + plain(max) : "")
                        + "。多出来的请退回供应商，要留下的先由采购改采购单数量");
            }
            Batch b = quarantine(po, item, r, listed, po.getPoNo());
            String batchNo = b.getBatchNo();
            String actualLot = b.getExtBatchNo();
            if (shipment != null) {
                b.setPoShipmentId(shipment.getId());
            }
            received.add(new Received(item, b.getMakerName(), line.getMakerName()));
            // COA 只适用于通知上申报的批号，批号有差异时仍按实物收货。
            PoShipmentLine sl = shipmentLineMap.get(r.poLineId());
            if (sl != null && actualLot.equals(sl.getExtBatchNo())) {
                b.setCoaNo(sl.getCoaNo());
                if (sl.getCoaAttachmentId() != null) {
                    attachmentService.linkShipmentCoaToBatch(sl.getCoaAttachmentId(), b.getId(), sl.getCoaNo());
                }
            }
            if (r.check() != null) {
                ReceiptCheck check = receiptChecks.save(b, item, r.check());
                if (check.status() == com.cosmetic.scm.domain.rules.ReceiptCheckRule.Status.ISSUE) {
                    notes.add(item.getName() + " 来料验收：" + ReceiptCheckService.describe(check, item));
                }
            } else {
                unchecked.add(batchNo);
            }
            line.setReceivedQty(line.getReceivedQty().add(r.qty()));
            if (line.getReceivedQty().compareTo(line.getQty()) > 0) {
                notes.add(item.getName() + " 订购 " + plain(line.getQty()) + "，累计收货 " + plain(line.getReceivedQty()) + "，超收 "
                        + plain(line.getReceivedQty().subtract(line.getQty())) + "，在允许的 " + plain(overPct) + "% 以内");
            }
            lines.save(line);
            made.add(batchNo);
        }
        boolean allDone = lineMap.values().stream().allMatch(l -> l.remaining().signum() == 0);
        po.setStatus(allDone ? PoStatus.RECEIVED : PoStatus.PARTIAL);
        po.setLastReceivedOn(today);
        orders.save(po);
        if (shipment != null) {
            shipment.setStatus(ShipmentStatus.RECEIVED);
            shipments.save(shipment);
        }
        // 订单收齐就结束其它通知。实际批次没有与这些通知核对，不能标为已收货。
        if (allDone) {
            settleShipments(poId, ShipmentStatus.CLOSED);
        }
        requestProgress.settle(poId);
        List<String> warnings = supplierWarnings(po, received.stream().map(Received::item).distinct().toList());
        warnings.addAll(sourceWarnings(po, received, listed));
        warnings.addAll(notes);
        if (!unchecked.isEmpty()) {
            warnings.add("还没登记来料验收 " + String.join("、", unchecked));
        }
        audit.log("采购收货", po.getPoNo(), "生成待检批次 " + String.join("、", made)
                + (warnings.isEmpty() ? "" : "。收货时提醒：" + String.join("；", warnings)));
        return made;
    }

    /** 到货的一批：核对仓库、日期，生成待检批次并入库。采购收货和换货到货共用，docRef 是库存流水上的单号。 */
    Batch quarantine(PurchaseOrder po, Item item, ReceiveLineReq r, com.cosmetic.scm.approvedlist.ApprovedSources.Checker listed, String docRef) {
        LocalDate today = time.today();
        Warehouse wh = lookup.warehouse(r.warehouseId());
        if (wh.getKind() != WarehouseKind.OWN) {
            throw new BizException("采购收货只能入自有仓");
        }
        LocalDate mfg = r.mfgDate() == null ? today : r.mfgDate();
        if (mfg.isAfter(today)) {
            throw new BizException(item.getName() + " 的生产日期不能晚于今天");
        }
        LocalDate exp = r.expDate() != null ? r.expDate() : ShelfLife.expiryFrom(mfg, item.getShelfMonths());
        if (exp != null && !exp.isAfter(mfg)) {
            throw new BizException(item.getName() + " 的有效期必须晚于生产日期");
        }
        if (exp != null && exp.isBefore(today)) {
            throw new BizException(item.getName() + " 来料已过有效期 " + exp + "，不能收货");
        }
        String batchNo = docNo.next(item.getItemType() == ItemType.PK ? "P" : "R", today);
        Batch b = inventory.createBatch(batchNo, item, mfg, exp, BatchStatus.QUARANTINE, SourceType.PO, po.getPoNo(),
                po.getSupplierId(), r.extBatchNo().trim(), r.qty());
        // 没填的留空，不能拿采购单上的顶替：要登记的是包装标签上实际的生产企业
        b.setMakerName(r.makerName() == null || r.makerName().isBlank() ? null
                : listed.makerFor(po.getSupplierId(), item.getId(), r.makerName()));
        inventory.change(b, wh.getId(), r.qty(), TxnType.RECEIPT, docRef);
        return b;
    }

    /** 收货时的提醒：供应商和物料现在的状态、名录、生产企业和采购单是不是一致。 */
    List<String> arrivalWarnings(PurchaseOrder po, Item item, String maker, String ordered, com.cosmetic.scm.approvedlist.ApprovedSources.Checker listed) {
        List<String> out = supplierWarnings(po, List.of(item));
        out.addAll(sourceWarnings(po, List.of(new Received(item, maker, ordered)), listed));
        return out;
    }

    @Transactional(readOnly = true)
    public List<ReceiptLimit> receiptLimits(Long poId) {
        if (!orders.existsById(poId)) {
            throw BizException.notFound("采购单");
        }
        PurchaseRule rule = rules.current();
        return lines.findByPoIdOrderByLineNo(poId).stream().map(l -> {
            BigDecimal pct = rule.overReceiptPct(lookup.item(l.getItemId()).getItemType());
            return new ReceiptLimit(l.getId(), OverReceiptRule.receivable(l.getQty(), l.getReceivedQty(), pct), pct);
        }).toList();
    }

    /** 下单以后供应商或物料的状态变了，收货时提醒。货已经到了，照常收进待检，能不能用由质量部判断。 */
    @Transactional(readOnly = true)
    public List<String> receiptWarnings(Long poId) {
        PurchaseOrder po = orders.findById(poId).orElseThrow(() -> BizException.notFound("采购单"));
        Map<Long, Item> im = lookup.itemMap();
        List<PoLine> left = lines.findByPoIdOrderByLineNo(poId).stream().filter(l -> l.remaining().signum() > 0).toList();
        List<String> out = supplierWarnings(po, left.stream().map(l -> im.get(l.getItemId())).toList());
        // 还没收货，按采购单写的生产企业核对
        var listed = approvedSources.ofSuppliers(List.of(po.getSupplierId()));
        String supplier = lookup.partner(po.getSupplierId()).getName();
        for (PoLine l : left) {
            var state = listed.order(po.getSupplierId(), l.getItemId(), l.getMakerName());
            String text = listed.text(state, supplier, im.get(l.getItemId()).getName(), po.getSupplierId(), l.getItemId(), l.getMakerName());
            if (text != null) {
                out.add(text);
            }
        }
        // 换来的货不占原单的未收数量，在这里收会记成原单收货
        for (SupplierReturn r : supplierReturns.findAwaitingReplacementOf(po.getSupplierId(), SupplierReturnStatus.DONE)) {
            Batch b = inventory.batch(r.getBatchId());
            if (po.getPoNo().equals(b.getSourceNo())) {
                out.add("退供单 " + r.getReturnNo() + " 还有 " + im.get(b.getItemId()).getName() + " " + plain(r.replaceLeft())
                        + " 没换回。换来的货请到“退供 → 换货跟踪”收，不要在这里收");
            }
        }
        return out;
    }

    /** 一行到货：登记的生产企业和采购单上写的。 */
    private record Received(Item item, String maker, String ordered) {
    }

    private List<String> sourceWarnings(PurchaseOrder po, List<Received> received, com.cosmetic.scm.approvedlist.ApprovedSources.Checker listed) {
        String supplier = lookup.partner(po.getSupplierId()).getName();
        List<String> out = new ArrayList<>();
        for (Received r : received) {
            var state = listed.batch(po.getSupplierId(), r.item().getId(), r.maker());
            String text = listed.text(state, supplier, r.item().getName(), po.getSupplierId(), r.item().getId(), r.maker());
            if (text != null) {
                out.add(text);
            }
            if (r.maker() != null && r.ordered() != null && !com.cosmetic.scm.domain.rules.ApprovedSourceRule.makerKey(r.maker())
                    .equals(com.cosmetic.scm.domain.rules.ApprovedSourceRule.makerKey(r.ordered()))) {
                out.add(r.item().getName() + " 实际由 " + r.maker() + " 生产，采购单写的是 " + r.ordered());
            }
        }
        return out.stream().distinct().toList();
    }

    List<String> supplierWarnings(PurchaseOrder po, List<Item> received) {
        List<String> out = new ArrayList<>();
        Partner supplier = lookup.partner(po.getSupplierId());
        if (!supplier.isQualified()) {
            out.add(supplier.getName() + " 已不在合格供应商名录内");
        }
        if (supplier.licenseExpired(time.today())) {
            out.add(supplier.getName() + " 的资质已于 " + supplier.getLicenseExpiry() + " 过期");
        }
        out.addAll(supplierFiles.expiredTexts(supplier));
        var rules = regulatory.materialRules(received);
        for (Item item : received) {
            if (rules.get(item.getId()).banned()) {
                out.add(item.getName() + " 是禁用原料，检验时不能放行，请联系质量部处理");
            }
        }
        return out;
    }

    private PoShipment lockShipmentForReceipt(PurchaseOrder po, Long shipmentId) {
        if (shipmentId == null) {
            return null;
        }
        PoShipment shipment = shipments.lockById(shipmentId).filter(s -> po.getId().equals(s.getPoId()))
                .orElseThrow(() -> new BizException("送货通知不属于采购单 " + po.getPoNo()));
        if (shipment.getStatus() != ShipmentStatus.OPEN) {
            throw new BizException("送货通知 " + shipment.getShipmentNo() + " 当前为" + shipment.getStatus().getLabel() + "，请刷新后重新收货");
        }
        return shipment;
    }

    private void settleShipments(Long poId, ShipmentStatus to) {
        // 采购单已加锁，不会新增通知。逐条按主键锁定并复查，保留供应商先完成的取消操作。
        for (Long id : shipments.findIdsByPoIdAndStatus(poId, ShipmentStatus.OPEN)) {
            shipments.lockById(id).filter(s -> s.getStatus() == ShipmentStatus.OPEN).ifPresent(s -> s.setStatus(to));
        }
    }

    /** 送货通知视图。poLines 是这些通知所属采购单的行。 */
    public Map<Long, List<ShipmentView>> shipmentViews(Collection<Long> poIds, Map<Long, PoLine> poLines, Map<Long, Item> im,
                                                       boolean showReceiptDispute) {
        if (poIds.isEmpty()) {
            return Map.of();
        }
        List<PoShipment> list = shipments.findByPoIdInOrderByIdDesc(poIds);
        Map<Long, List<PoShipmentLine>> byShipment = shipmentLines.findByShipmentIdInOrderById(list.stream().map(PoShipment::getId).toList())
                .stream().collect(Collectors.groupingBy(PoShipmentLine::getShipmentId));
        Map<Long, List<ShipmentView>> out = new HashMap<>();
        for (PoShipment s : list) {
            out.computeIfAbsent(s.getPoId(), k -> new ArrayList<>())
                    .add(shipmentView(s, byShipment.getOrDefault(s.getId(), List.of()), poLines, im, showReceiptDispute));
        }
        return out;
    }

    static ShipmentView shipmentView(PoShipment shipment, List<PoShipmentLine> shipmentLines, Map<Long, PoLine> poLines,
                                     Map<Long, Item> items, boolean showReceiptDispute) {
        List<ShipmentLineView> lv = shipmentLines.stream().map(l -> {
            Item item = items.get(poLines.get(l.getPoLineId()).getItemId());
            return new ShipmentLineView(l.getId(), l.getPoLineId(), item.getCode(), item.getName(), item.getUnit(), l.getQty(),
                    l.getExtBatchNo(), l.getMfgDate(), l.getExpDate(), l.getCoaNo(), l.getCoaAttachmentId());
        }).toList();
        return new ShipmentView(shipment.getId(), shipment.getShipmentNo(), shipment.getShipDate(), shipment.getStatus(),
                shipment.getStatus().getLabel(), shipment.getNote(), shipment.getCreatedBy(), shipment.getCreatedAt(), lv,
                shipment.getReceiptDisputedAt() != null, showReceiptDispute ? ReceiptDisputeService.disputeView(shipment) : null);
    }

    private PoView toView(PurchaseOrder po, List<PoLine> poLines, Map<Long, Item> im, Map<Long, Partner> pm) {
        Map<Long, PoLine> lineMap = poLines.stream().collect(Collectors.toMap(PoLine::getId, l -> l));
        return toView(po, poLines, im, pm, shipmentViews(List.of(po.getId()), lineMap, im, false).getOrDefault(po.getId(), List.of()), users.partnersWithAccounts(),
                poChanges.existsByPoIdAndStatus(po.getId(), PoChangeStatus.PENDING), requestProgress.requestNos(List.of(po.getId())).getOrDefault(po.getId(), List.of()));
    }

    private PoView toView(PurchaseOrder po, List<PoLine> poLines, Map<Long, Item> im, Map<Long, Partner> pm, List<ShipmentView> sv, Set<Long> withPortal, boolean changePending, List<String> requestNos) {
        Partner s = pm.get(po.getSupplierId());
        // 单价只给采购和财务看。仓库收货、车间领料不需要知道价格
        boolean showPrice = com.cosmetic.scm.security.PriceAccess.allowed();
        List<PoLineView> lv = poLines.stream()
                .sorted((a, b) -> Integer.compare(a.getLineNo(), b.getLineNo()))
                .map(l -> {
                    Item i = im.get(l.getItemId());
                    return new PoLineView(l.getId(), l.getLineNo(), i.getId(), i.getCode(), i.getName(),
                            i.getItemType().name(), i.getUnit(), i.getShelfMonths(), l.getQty(), l.getReceivedQty(),
                            l.remaining(), showPrice ? l.getUnitPrice() : null, showPrice ? l.getTaxRate() : null, l.getMakerName());
                }).toList();
        return new PoView(po.getId(), po.getPoNo(), po.getSupplierId(), s == null ? null : s.getName(),
                po.getOrderDate(), po.getStatus(), po.getStatus().getLabel(), po.getCreatedBy(), po.getCreatedAt(), lv, po.getCloseReason(), po.getClosedBy(), po.getClosedAt(),
                po.getExpectedDate(), po.getPromisedDate(), po.getSupplierConfirmedAt(),
                po.getSupplierRejectedAt(), po.getSupplierRejectedBy(), po.getSupplierRejectReason(), po.getLastReceivedOn(),
                sv, withPortal.contains(po.getSupplierId()),
                po.getApprovalStatus(), po.getApprovalStatus().getLabel(), po.getApprovalReason(), po.getApprovedBy(), po.getApprovedAt(),
                po.getApprovalNote(), po.getRevisionNo(), changePending, requestNos);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
