package com.cosmetic.scm.dashboard;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.domain.rules.DeliveryRule;
import com.cosmetic.scm.domain.rules.OemQsoRule;
import com.cosmetic.scm.oemqso.OemQsoRepository;
import com.cosmetic.scm.oemqso.OemQsoTerms;
import com.cosmetic.scm.audit.AuditLog;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.complaint.ComplaintService;
import com.cosmetic.scm.complaint.ComplaintService.ComplaintView;
import com.cosmetic.scm.dealer.DealerService;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.domain.rules.SettlementRule;
import com.cosmetic.scm.integration.IntegrationService;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.inventory.InventoryService.BatchView;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.MasterDtos.PartnerView;
import com.cosmetic.scm.oemportal.OemReport;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.mes.EquipmentService;
import com.cosmetic.scm.plm.FilingService;
import com.cosmetic.scm.plm.FormulaService;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.qms.DeviationService;
import com.cosmetic.scm.qms.RetainService;
import com.cosmetic.scm.qms.SupplierAuditService;
import com.cosmetic.scm.recall.RecallService;
import com.cosmetic.scm.recall.RecallService.RecallView;
import com.cosmetic.scm.sales.SalesOrderRepository;
import com.cosmetic.scm.salesreturn.ReturnService;
import com.cosmetic.scm.settlement.SupplierStatement;
import com.cosmetic.scm.supplierreturn.SupplierReturn;
import com.cosmetic.scm.supplierreturn.SupplierReturnService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 总览：主线各环节数量 + 待办 + 最近操作。 */
@Service
@RequiredArgsConstructor
public class DashboardService {
    private final OemQsoRepository oemQsos;

    /** 成品剩余效期低于此比例时列为临期。 */
    private static final double NEAR_EXPIRY_RATIO = 0.5;

    private final PurchaseOrderRepository purchaseOrders;
    private final com.cosmetic.scm.purchase.PoShipmentRepository poShipments;
    private final com.cosmetic.scm.sourcing.RfqRepository rfqRepo;
    private final com.cosmetic.scm.supplierreturn.SupplierReturnRepository supplierReturns;
    private final SupplierReturnService supplierReturnService;
    private final com.cosmetic.scm.settlement.SupplierStatementRepository statementRepo;
    private final com.cosmetic.scm.settlement.CustomerStatementRepository customerStatementRepo;
    private final BatchRepository batches;
    private final MfgOrderRepository mfgOrders;
    private final SalesOrderRepository salesOrders;
    private final com.cosmetic.scm.sales.SoLineRepository soLines;
    private final InventoryService inventory;
    private final MasterService master;
    private final MasterLookup lookup;
    private final ComplaintService complaints;
    private final RecallService recalls;
    private final ReturnService returns;
    private final com.cosmetic.scm.quality.QualityService quality;
    private final com.cosmetic.scm.production.ProductionService production;
    private final OemReportRepository oemReports;
    private final DealerService dealers;
    private final IntegrationService integration;
    private final com.cosmetic.scm.serial.SerialService serials;
    private final DeviationService deviations;
    private final SupplierAuditService supplierAudits;
    private final RetainService retains;
    private final FormulaService formulas;
    private final FilingService filings;
    private final EquipmentService equipment;
    private final AuditService audit;
    private final List<TodoProvider> todoProviders;
    private final TimeProvider time;

    public record Counts(long openPurchaseOrders, long quarantine, long availableMaterialBatches,
                         long wipOrders, long pendingRelease, long shipped30d, long openComplaints,
                         long openRecalls, long pendingReturns) {
    }

    /**
     * kind: QC / RELEASE / MO_ISSUE / MO_COMPLETE / LICENSE / NEAR_EXPIRY / EXPIRED_MATERIAL / RECALL / ADVERSE / COMPLAINT / RETURN /
     * OEM_REPORT / DEALER_ORDER / CHANNEL_FAILED / DEVIATION / CAPA / SUPPLIER_AUDIT / RETAIN / FORMULA / FILING / EQUIPMENT；
     * level: warn / info / bad / muted
     */
    public record Todo(String kind, String label, String level, String title, String ref, String detail, String route) {
    }

    public record Summary(Counts counts, List<Todo> todos, List<AuditLog> recent, int todoTotal) {
    }

    /** 总览每类待办最多显示这么多条。几千条放在一个页面上没人看得完，响应还会很大。 */
    static final int MAX_TODOS_PER_KIND = 30;

    /** 页面上的一条待办。mine：归当前账号的岗位处理。 */
    public record TodoItem(String kind, String label, String level, String title, String ref, String detail, String route, boolean mine) {
    }

    /** todoTotal、mineTotal 是截断之前的数量；personal：这个账号的岗位会收到待办，页面默认只看“我的”。 */
    public record Display(Counts counts, List<TodoItem> todos, List<AuditLog> recent, int todoTotal, int mineTotal, boolean personal) {
    }

    /** 当前账号看到的总览：待办都能看，标出哪些归自己的岗位处理。管理员和只读账号默认看全部。 */
    public Display displayFor(Summary s, Set<Role> roles) {
        Predicate<String> mine = kind -> TodoRouting.concerns(kind, roles, todoProviders);
        int mineTotal = (int) s.todos().stream().filter(t -> mine.test(t.kind())).count();
        return new Display(s.counts(), shown(s, mine), s.recent(), s.todoTotal(), mineTotal,
                roles.stream().noneMatch(r -> r == Role.ADMIN || r == Role.VIEWER));
    }

    /** 给页面显示：每类超出的部分合并成一行“还有 N 条”。todoTotal 仍是全部数量；每日提醒直接用 summary()，不受影响。 */
    public static List<TodoItem> shown(Summary s, Predicate<String> mine) {
        Map<String, Long> totals = s.todos().stream().collect(java.util.stream.Collectors.groupingBy(Todo::kind, java.util.stream.Collectors.counting()));
        Map<String, Integer> shown = new java.util.HashMap<>();
        List<TodoItem> out = new ArrayList<>();
        for (Todo t : s.todos()) {
            int n = shown.merge(t.kind(), 1, Integer::sum);
            if (n <= MAX_TODOS_PER_KIND) {
                out.add(new TodoItem(t.kind(), t.label(), t.level(), t.title(), t.ref(), t.detail(), t.route(), mine.test(t.kind())));
            } else if (n == MAX_TODOS_PER_KIND + 1) {
                out.add(new TodoItem("MORE", t.label(), "muted", "还有 " + (totals.get(t.kind()) - MAX_TODOS_PER_KIND) + " 条", "—", "到对应页面查看全部", t.route(), mine.test(t.kind())));
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Summary summary() {
        LocalDate today = time.today();
        long availableMaterial = batches.countMaterialInStock(BatchStatus.RELEASED, ItemType.FG);
        List<MfgOrder> wip = mfgOrders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED));
        List<RecallView> openRecalls = recalls.open();
        List<ComplaintView> openComplaints = complaints.open();
        long pendingReturns = returns.pendingLines();
        Counts counts = new Counts(
                purchaseOrders.countByStatusIn(List.of(PoStatus.OPEN, PoStatus.PARTIAL)),
                batches.countByStatus(BatchStatus.QUARANTINE),
                availableMaterial,
                wip.size(),
                batches.countByStatus(BatchStatus.PENDING_RELEASE),
                salesOrders.countByOrderDateGreaterThanEqual(today.minusDays(30)),
                openComplaints.size(),
                openRecalls.size(),
                pendingReturns);

        List<Todo> todos = new ArrayList<>();
        for (RecallView r : openRecalls) {
            todos.add(new Todo("RECALL", "召回进行中", "bad", r.itemName(), r.batchNo(),
                    r.recallNo() + " · 已通知 " + r.notifiedCount() + "/" + r.notices().size() + " 个客户 · 已回收 "
                            + plain(r.recoveredQty()) + "/" + plain(r.shippedQty().subtract(r.returnedQty())), "/quality-events?tab=recalls&recall=" + r.id()));
        }
        for (ComplaintView c : openComplaints) {
            if ("PENDING".equals(c.reportState()) || "OVERDUE".equals(c.reportState())) {
                boolean overdue = "OVERDUE".equals(c.reportState());
                todos.add(new Todo("ADVERSE", overdue ? "不良反应上报已超期" : "不良反应待上报", overdue ? "bad" : "warn",
                        c.itemName() + "（" + c.severityLabel() + "）", c.complaintNo(),
                        (overdue ? "应于 " : "须于 ") + c.reportDeadline() + " 前上报", "/quality-events"));
            } else {
                todos.add(new Todo("COMPLAINT", "投诉待处理", "muted", c.itemName(), c.complaintNo(),
                        c.categoryLabel() + " · " + c.channel() + " · " + c.stageLabel(), "/quality-events"));
            }
        }
        addQualitySystemTodos(todos);
        Map<Long, MfgOrder> wipById = wip.stream().collect(java.util.stream.Collectors.toMap(MfgOrder::getId, m -> m));
        for (OemReport r : oemReports.findByStatus(OemReportStatus.SUBMITTED)) {
            MfgOrder m = wipById.get(r.getMoId());
            if (m != null) {
                todos.add(new Todo("OEM_REPORT", "受托厂已申报完工", "info", lookup.item(m.getFgItemId()).getName(),
                        m.getMoNo(), "产量 " + plain(r.getActualQty()) + "，出厂报告 " + r.getReleaseReportNo() + "，待确认入库",
                        "/production"));
            }
        }
        long dealerPending = dealers.pendingCount();
        if (dealerPending > 0) {
            todos.add(new Todo("DEALER_ORDER", "经销商订单待审核", "warn", dealerPending + " 张经销商订货单", "—",
                    "审核通过即按先到期先出生成出库单", "/dealer-orders"));
        }
        // 总览所有内部岗位都能看，这里的文字不能带价格和金额（SourcingSettlementTest 会扫）
        // 供应商已发货等收货；到了交期还没到齐的采购单（交期看供应商回复，没回复看采购期望）
        List<com.cosmetic.scm.purchase.PoShipment> openShipments = poShipments.findByStatusOrderById(com.cosmetic.scm.domain.ShipmentStatus.OPEN);
        if (!openShipments.isEmpty()) {
            Map<Long, com.cosmetic.scm.purchase.PurchaseOrder> pos = purchaseOrders.findAllById(openShipments.stream()
                    .map(com.cosmetic.scm.purchase.PoShipment::getPoId).toList()).stream()
                    .collect(java.util.stream.Collectors.toMap(com.cosmetic.scm.purchase.PurchaseOrder::getId, p -> p));
            for (com.cosmetic.scm.purchase.PoShipment s : openShipments) {
                com.cosmetic.scm.purchase.PurchaseOrder po = pos.get(s.getPoId());
                todos.add(new Todo("SHIPMENT", "供应商已发货", "info", lookup.partner(po.getSupplierId()).getName(), s.getShipmentNo(),
                        "采购单 " + po.getPoNo() + "，发货日期 " + s.getShipDate(), "/purchase"));
            }
        }
        for (com.cosmetic.scm.purchase.PurchaseOrder po : purchaseOrders.findOverdue(List.of(PoStatus.OPEN, PoStatus.PARTIAL), today)) {
            todos.add(new Todo("PO_LATE", "采购单超交期", "warn", lookup.partner(po.getSupplierId()).getName(), po.getPoNo(),
                    "交期 " + (po.getPromisedDate() != null ? po.getPromisedDate() : po.getExpectedDate()) + "，还没到齐", "/purchase"));
        }
        var receiptDisputes = poShipments.findByReceiptResolvedAtIsNullAndReceiptDisputedAtIsNotNullOrderByReceiptDisputedAtAscIdAsc();
        if (!receiptDisputes.isEmpty()) {
            var disputedOrders = purchaseOrders.findAllById(receiptDisputes.stream().map(s -> s.getPoId()).distinct().toList())
                    .stream().collect(java.util.stream.Collectors.toMap(com.cosmetic.scm.purchase.PurchaseOrder::getId, p -> p));
            for (var notice : receiptDisputes) {
                var po = disputedOrders.get(notice.getPoId());
                todos.add(new Todo("RECEIPT_DISPUTE", "收货异议待处理", "warn", lookup.partner(po.getSupplierId()).getName(),
                        notice.getShipmentNo(), "采购单 " + po.getPoNo(), "/purchase?receiptDispute=" + notice.getId()));
            }
        }
        // 各模块的 TodoProvider，按 @Order 排（见各实现类）：法规目录、合规和标签、销售记录、质量安全负责人、委托生产合同、受托生产监督、
        // 品牌供料标准、贮存、运输、批次更正、留样地点、召回演练、GMP 自查、受控文件和变更、新品、质量标准、协议价、稳定性
        todoProviders.forEach(p -> todos.addAll(p.todos()));
        for (com.cosmetic.scm.supplierreturn.SupplierReturn r : supplierReturns.findByStatusOrderById(com.cosmetic.scm.domain.SupplierReturnStatus.PENDING)) {
            todos.add(new Todo("SUPPLIER_RETURN", "退供待签批", "warn", lookup.partner(r.getSupplierId()).getName(), r.getReturnNo(), r.getReason(), "/supplier-returns?no=" + r.getReturnNo()));
        }
        for (com.cosmetic.scm.supplierreturn.SupplierReturn r : supplierReturns.findByStatusAndShippedAtIsNullAndSupplierConfirmedAtIsNullOrderById(com.cosmetic.scm.domain.SupplierReturnStatus.DONE)) {
            todos.add(new Todo("SUPPLIER_RETURN_SHIP", "退供待登记物流", "warn", lookup.partner(r.getSupplierId()).getName(),
                    r.getReturnNo(), "质量已签批，请登记承运商和运单号", "/supplier-returns?no=" + r.getReturnNo()));
        }
        for (SupplierReturn r : supplierReturnService.awaitingOfflineReceipts()) {
            todos.add(new Todo("SUPPLIER_RETURN_OFFLINE", "退供待代录签收", "warn", lookup.partner(r.getSupplierId()).getName(),
                    r.getReturnNo(), "请在收到回单后登记签收", "/supplier-returns?no=" + r.getReturnNo()));
        }
        for (var r : supplierReturnService.proofMissing()) {
            todos.add(new Todo("SUPPLIER_RETURN_PROOF", "退回销毁没有证明文件", "warn", r.supplierName(), r.returnNo(),
                    r.batchNo() + " 由受托厂销毁，请上传照片或销毁证明", "/supplier-returns?no=" + r.returnNo()));
        }
        for (com.cosmetic.scm.sourcing.Rfq r : rfqRepo.findWaitingAward(com.cosmetic.scm.domain.RfqStatus.OPEN, com.cosmetic.scm.domain.RfqStatus.CLOSED, today)) {
            todos.add(new Todo("RFQ_AWARD", "询价待定标", "warn", r.getTitle(), r.getRfqNo(), "报价已截止，请比价定标", "/sourcing"));
        }
        for (SupplierStatement s : statementRepo.findByStatusInOrderById(List.of(StatementStatus.DISPUTED, StatementStatus.INVOICED, StatementStatus.APPROVED))) {
            String name = lookup.partner(s.getSupplierId()).getName();
            String route = "/settlement?no=" + s.getStatementNo();
            switch (s.getStatus()) {
                case DISPUTED -> todos.add(new Todo("STATEMENT_DISPUTE", "对账单有异议", "warn", name, s.getStatementNo(), s.getDisputeNote(), route));
                case INVOICED -> todos.add(new Todo("STATEMENT_APPROVE", "对账单待审批", "warn", name, s.getStatementNo(), "发票 " + s.getInvoiceNo() + "，请财务审批", route));
                case APPROVED -> {
                    if (s.outstandingAmount().signum() != 0) {
                        todos.add(statementCashTodo(s, name, route, today));
                    }
                }
                default -> { }
            }
        }
        for (SupplierStatement s : statementRepo.findByStatusAndInvoiceReviewVersionGreaterThanOrderById(StatementStatus.CONFIRMED, 0)) {
            todos.add(new Todo("STATEMENT_INVOICE_FIX", "对账发票待更正", "warn", lookup.partner(s.getSupplierId()).getName(), s.getStatementNo(),
                    "请跟进供应商重提发票，或由采购代登记", "/settlement?no=" + s.getStatementNo()));
        }
        for (com.cosmetic.scm.settlement.CustomerStatement ar : customerStatementRepo.findByStatusInOrderById(List.of("APPROVED"))) {
            if (ar.outstandingAmount().signum() <= 0) {
                continue;
            }
            String cname = lookup.partner(ar.getCustomerId()).getName();
            LocalDate due = ar.getDueDate();
            long lateDays = SettlementRule.overdueDays(due, today, false);
            if (lateDays > 0) {
                todos.add(new Todo("AR_COLLECT", "客户回款已逾期", "bad", cname, ar.getStatementNo(),
                        "到期日 " + due + "，已逾期 " + lateDays + " 天", "/settlement?tab=ar"));
            } else if (today.equals(due)) {
                todos.add(new Todo("AR_COLLECT", "客户回款今日到期", "warn", cname, ar.getStatementNo(),
                        "请核对并登记客户回款", "/settlement?tab=ar"));
            } else if (due != null && !due.isAfter(today.plusDays(7))) {
                todos.add(new Todo("AR_COLLECT", "客户回款即将到期", "info", cname, ar.getStatementNo(),
                        "到期日 " + due, "/settlement?tab=ar"));
            }
        }
        // 出库行没有单价：补上之前不进应收、不占信用额度（待办不带金额）
        for (Object[] r : soLines.countUnpricedUnbilledByCustomer()) {
            com.cosmetic.scm.master.Partner c = lookup.partner((Long) r[0]);
            todos.add(new Todo("SO_UNPRICED", "出库行没有单价", "warn", c.getName(), c.getCode(),
                    r[1] + " 行出库没有单价（最早 " + r[2] + "），补上前不进应收、不占信用额度", "/sales?tab=unpriced&customerId=" + r[0]));
        }
        long channelFailed = integration.failedCount();
        if (channelFailed > 0) {
            todos.add(new Todo("CHANNEL_FAILED", "电商订单出库失败", "bad", channelFailed + " 张电商订单", "—",
                    "查看失败原因，补货后重试", "/integration"));
        }
        long serialAnomalies = serials.suspiciousCount();
        if (serialAnomalies > 0) {
            todos.add(new Todo("SERIAL_ANOMALY", "疑似异常防伪扫码", "warn", serialAnomalies + " 个防伪码高频重复扫码", "—",
                    "单码扫码达到 " + com.cosmetic.scm.serial.SerialService.DEFAULT_ANOMALY_THRESHOLD + " 次及以上，请核查仿冒或窜货风险", "/serials"));
        }
        if (pendingReturns > 0) {
            todos.add(new Todo("RETURN", "退货待处置", "warn", pendingReturns + " 行退货在隔离区", "—",
                    "由质量人员判定转可售或报废", "/returns"));
        }
        long ncrPending = quality.ncrDispositions().stream()
                .filter(r -> !"CLOSED".equals(r.closureState()) && r.onHand() != null && r.onHand().signum() > 0)
                .count();
        if (ncrPending > 0) {
            todos.add(new Todo("NCR_DISPOSITION", "不合格品待处置", "bad", ncrPending + " 个不合格/冻结批次在库", "—",
                    "请及时发起退供、登记偏差或报废清零", "/quality?tab=ncr"));
        }
        long unbilledArReturns = returns.closureSummary().disposedUnbilledArLines();
        if (unbilledArReturns > 0) {
            todos.add(new Todo("RETURN_AR_OFFSET", "客退待冲减应收", "warn", unbilledArReturns + " 行已处置客退未冲减应收", "—",
                    "请到客户应收对账单核对冲减", "/returns"));
        }
        long overuseItems = production.materialVariance().stream()
                .filter(v -> "OVERUSE".equals(v.state()))
                .count();
        if (overuseItems > 0) {
            todos.add(new Todo("MATERIAL_OVERUSE", "生产物料超耗预警", "warn", overuseItems + " 项生产/委外领料超耗", "—",
                    "请核对物料平衡并在委外对账时评估扣款", "/production?tab=variance"));
        }
        for (BatchView b : inventory.listBatches(List.of(BatchStatus.QUARANTINE), null)) {
            todos.add(new Todo("QC", "物料待检", "warn", b.itemName(), b.batchNo(),
                    plain(b.qtyIn()) + " " + b.unit() + " · " + nullToDash(b.partnerName()), "/quality"));
        }
        for (BatchView b : inventory.listBatches(List.of(BatchStatus.PENDING_RELEASE), null)) {
            if (b.qsoReview() != null && b.qsoReview().status() != OemQsoRule.Status.OK) {
                todos.add(new Todo("OEM_QSO_REVIEW", "受托厂负责人审核待核对", "warn", b.itemName(), b.batchNo(),
                        b.partnerName() + " · " + b.qsoReview().description(), "/quality"));
            }
            todos.add(new Todo("RELEASE", "待上市放行", "info", b.itemName(), b.batchNo(),
                    plain(b.qtyIn()) + " · " + nullToDash(b.partnerName()), "/quality"));
        }
        Map<Long, Item> im = lookup.itemMap();
        for (MfgOrder m : wip) {
            boolean planned = m.getStatus() == MoStatus.PLANNED;
            if (planned && !m.visibleToFactory()) {
                continue; // 待审批的另有待办，批准以后才能发料
            }
            long late = DeliveryRule.daysLate(m.getPlannedDate(), today);
            todos.add(new Todo(planned ? "MO_ISSUE" : "MO_COMPLETE", planned ? "待发料" : "待完工",
                    late > DeliveryRule.GRACE_DAYS ? "bad" : late > 0 ? "warn" : "muted",
                    im.get(m.getFgItemId()).getName() + " × " + plain(m.remainingQty()), m.getMoNo(),
                    "计划 " + m.getPlannedDate() + (late > 0 ? "，已超期 " + late + " 天" : ""), "/production"));
        }
        var factoryIds = wip.stream().filter(m -> m.getMoType() == com.cosmetic.scm.domain.MoType.OEM)
                .map(MfgOrder::getFactoryId).collect(java.util.stream.Collectors.toSet());
        var terms = OemQsoTerms.load(oemQsos, factoryIds);
        for (PartnerView p : master.listPartners()) {
            if (factoryIds.contains(p.id()) && OemQsoRule.on(terms.getOrDefault(p.id(), List.of()), today).isEmpty()) {
                todos.add(new Todo("OEM_QSO_MISSING", "受托厂未登记在任质量安全负责人", "warn", p.name(),
                        p.code(), "请按任命文件登记", "/master?tab=partners"));
            }
            if (p.kind() == PartnerKind.CUSTOMER) {
                continue;
            }
            if ("EXPIRED".equals(p.licenseState())) {
                todos.add(new Todo("LICENSE", "资质已过期", "bad", p.name(), p.licenseNo(),
                        "已于 " + p.licenseExpiry() + " 过期，系统已停止向其下单", "/master"));
            } else if ("EXPIRING".equals(p.licenseState())) {
                todos.add(new Todo("LICENSE", "资质 " + p.licenseDaysLeft() + " 天后到期", "warn", p.name(), p.licenseNo(),
                        "有效期至 " + p.licenseExpiry(), "/master"));
            }
        }
        // 查全部在库的已放行成品，不是“最近 N 个批次”：最老的批次才最可能临期
        // 先按日期过滤再组装视图：组装要查库存，几千个批次全组装一遍很慢
        List<com.cosmetic.scm.inventory.Batch> nearBatches = batches.findInStockByStatusAndItemType(BatchStatus.RELEASED, ItemType.FG).stream()
                .filter(b -> {
                    Double r = com.cosmetic.scm.domain.rules.ShelfLife.remainingRatio(b.getMfgDate(), b.getExpDate(), today);
                    return r != null && r < NEAR_EXPIRY_RATIO;
                }).toList();
        for (BatchView b : inventory.toViews(nearBatches)) {
            if (b.shelfRatio() != null && b.shelfRatio() < NEAR_EXPIRY_RATIO) {
                boolean expired = com.cosmetic.scm.domain.rules.ShelfLife.isExpired(b.expDate(), today);
                todos.add(new Todo("NEAR_EXPIRY", expired ? "成品已过期" : "成品临期", "bad", b.itemName(), b.batchNo(),
                        "剩余 " + plain(b.onHand()) + " · 效期至 " + b.expDate(), "/stock"));
            }
        }
        // 过期物料不能发料，但也不会有人主动看到：到发料时才报缺货就晚了
        for (BatchView b : inventory.toViews(batches.findExpiredMaterialsInStock(BatchStatus.RELEASED, today))) {
            todos.add(new Todo("EXPIRED_MATERIAL", "物料已过期", "bad", b.itemName(), b.batchNo(),
                    "剩余 " + plain(b.onHand()) + " " + b.unit() + " · 效期至 " + b.expDate() + "，请报废或判定处理", "/stock"));
        }
        // 最近操作来自审计日志，只给能看审计的岗位
        return new Summary(counts, todos, AuditService.viewAllowed() ? audit.list(null, 8) : List.of(), todos.size());
    }

    private Todo statementCashTodo(SupplierStatement s, String supplierName, String route, LocalDate today) {
        boolean refund = s.outstandingAmount().signum() < 0;
        LocalDate due = s.effectiveDueDate();
        long lateDays = SettlementRule.overdueDays(due, today, false);
        String kind = refund ? "STATEMENT_REFUND" : "STATEMENT_PAY";
        String action = refund ? "供应商退款" : "对账单付款";
        if (lateDays > 0) {
            return new Todo(kind, action + "已逾期", "bad", supplierName, s.getStatementNo(), "到期日 " + due + "，已逾期 " + lateDays + " 天", route);
        }
        if (today.equals(due)) {
            return new Todo(kind, action + "今日到期", "warn", supplierName, s.getStatementNo(), "请核对并登记" + (refund ? "退款" : "付款"), route);
        }
        return new Todo(kind, refund ? "待收供应商退款" : "对账单待付款", "info", supplierName, s.getStatementNo(), "到期日 " + due, route);
    }

    private void addQualitySystemTodos(List<Todo> todos) {
        for (DeviationService.DeviationView d : deviations.open()) {
            boolean major = d.level() != com.cosmetic.scm.domain.DeviationLevel.MINOR;
            todos.add(new Todo("DEVIATION", d.overdue() ? "偏差调查已超期" : "偏差处理中", d.overdue() ? "bad" : major ? "warn" : "muted",
                    d.title(), d.deviationNo(), d.levelLabel() + " · 期限 " + d.dueDate()
                    + (major && d.batchNo() != null ? " · 批次 " + d.batchNo() + " 不能放行" : ""), "/qms"));
        }
        for (DeviationService.CapaView c : deviations.openCapas()) {
            if (c.overdue()) {
                todos.add(new Todo("CAPA", "CAPA 已超期", "bad", c.description(), c.capaNo(), "负责人 " + c.owner() + " · 期限 " + c.dueDate(), "/qms?tab=capas"));
            } else if (c.status() == com.cosmetic.scm.domain.CapaStatus.DONE) {
                todos.add(new Todo("CAPA", "CAPA 待验证", "warn", c.description(), c.capaNo(), "已由 " + c.doneBy() + " 完成，待质量验证有效性", "/qms?tab=capas"));
            }
        }
        for (SupplierAuditService.PartnerRow p : supplierAudits.partnerRows()) {
            if ("OVERDUE".equals(p.dueState())) {
                todos.add(new Todo("SUPPLIER_AUDIT", "供应商审核已超期", "bad", p.name(), p.code(), "应于 " + p.nextAuditDate() + " 前审核", "/qms?tab=audits"));
            } else if ("DUE".equals(p.dueState())) {
                todos.add(new Todo("SUPPLIER_AUDIT", "供应商审核将到期", "warn", p.name(), p.code(), p.dueDaysLeft() + " 天后到期（" + p.nextAuditDate() + "）", "/qms?tab=audits"));
            }
        }
        for (RetainService.SampleView s : retains.dueForDestruction()) {
            todos.add(new Todo("RETAIN", "留样待销毁", "muted", s.itemName(), s.batchNo(), "保存期已于 " + s.retainUntil() + " 届满，剩余 " + s.remainingQty() + " 件", "/qms?tab=retains"));
        }
        for (EquipmentService.EquipmentView e : equipment.list()) {
            if (e.status() == com.cosmetic.scm.domain.EquipmentStatus.STOPPED) {
                continue;
            }
            if ("OVERDUE".equals(e.dueState())) {
                todos.add(new Todo("EQUIPMENT", "设备校准已过期", "bad", e.name(), e.code(),
                        (e.nextDue() == null ? "还没有校准记录" : "已于 " + e.nextDue() + " 到期") + "，不能用于批记录", "/qms?tab=equipment"));
            } else if ("DUE".equals(e.dueState())) {
                todos.add(new Todo("EQUIPMENT", "设备校准将到期", "warn", e.name(), e.code(), e.dueDaysLeft() + " 天后到期（" + e.nextDue() + "）", "/qms?tab=equipment"));
            }
        }
        long pendingFormula = formulas.pendingCount();
        if (pendingFormula > 0) {
            todos.add(new Todo("FORMULA", "配方待签批", "warn", pendingFormula + " 个配方版本", "—", "由质量安全负责人签批后生效", "/formulas"));
        }
        for (FilingService.FilingView f : filings.expiring()) {
            boolean expired = f.expiryDaysLeft() < 0;
            var renewal = f.renewal();
            boolean bad = expired || renewal != null && (renewal.state() == com.cosmetic.scm.domain.rules.RenewalRule.State.URGENT
                    || renewal.state() == com.cosmetic.scm.domain.rules.RenewalRule.State.MISSED);
            todos.add(new Todo("FILING", expired ? "注册证已到期" : "注册证将到期", bad ? "bad" : "warn", f.fgName(), f.filingNo(),
                    renewal == null ? (expired ? "已于 " : "有效期至 ") + f.expiryDate() + (expired ? " 到期，不能上市放行" : "")
                            : expired ? renewal.text() : "有效期至 " + f.expiryDate() + "，" + renewal.text(), "/formulas?tab=filings"));
        }
    }

    private static String plain(BigDecimal v) {
        return v == null ? "—" : v.stripTrailingZeros().toPlainString();
    }

    private static String nullToDash(String s) {
        return s == null ? "—" : s;
    }
}
