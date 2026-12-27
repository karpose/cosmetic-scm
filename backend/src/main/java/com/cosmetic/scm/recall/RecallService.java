package com.cosmetic.scm.recall;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.complaint.Complaint;
import com.cosmetic.scm.complaint.ComplaintRepository;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.RecallReportKind;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.sales.SalesOrder;
import com.cosmetic.scm.sales.SalesOrderRepository;
import com.cosmetic.scm.sales.SoAllocation;
import com.cosmetic.scm.sales.SoAllocationRepository;
import com.cosmetic.scm.salesreturn.SalesReturn;
import com.cosmetic.scm.salesreturn.SalesReturnLine;
import com.cosmetic.scm.salesreturn.SalesReturnLineRepository;
import com.cosmetic.scm.salesreturn.SalesReturnRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 产品召回（《化妆品监督管理条例》第四十四条）。由质量安全负责人发起：
 * 同一事务内冻结批次、按出库记录为每个收货客户生成通知；
 * 客户退回的货登记为“召回回收”的销售退货，计入回收进度；全部客户通知到位后才能关闭。
 */
@Service
@RequiredArgsConstructor
public class RecallService {

    private final RecallRepository recalls;
    private final RecallNoticeRepository notices;
    private final ComplaintRepository complaints;
    private final BatchRepository batches;
    private final SoAllocationRepository allocations;
    private final SalesOrderRepository salesOrders;
    private final SalesReturnRepository returns;
    private final SalesReturnLineRepository returnLines;
    private final InventoryService inventory;
    private final MasterLookup lookup;
    private final RecallReportRepository reports;
    private final RecallStopAckRepository stopAcks;
    private final com.cosmetic.scm.production.MfgOrderRepository mfgOrders;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /**
     * qualityIssue：是否因产品质量问题召回（留空按是），是的要向所在地省级药品监督管理部门报告；
     * stopProduction：是否停止这个成品的生产（留空按否；页面默认勾选，可能危害人体健康时应当停止生产）。
     */
    public record RecallReq(@NotBlank(message = "请填写批号") String batchNo,
                            Long complaintId,
                            @NotBlank(message = "请填写召回原因") @Size(max = 500) String reason,
                            @NotBlank(message = "请输入签批密码") String password,
                            Boolean qualityIssue,
                            Boolean stopProduction,
                            @Size(max = 16) String recallLevel,
                            List<@NotBlank @Size(max = 40) String> extraBatchNos) {

        public RecallReq(String batchNo, Long complaintId, String reason, String password) {
            this(batchNo, complaintId, reason, password, null, null, null, null);
        }

        public RecallReq(String batchNo, Long complaintId, String reason, String password, Boolean qualityIssue, Boolean stopProduction) {
            this(batchNo, complaintId, reason, password, qualityIssue, stopProduction, null, null);
        }
    }

    /** 向监管部门报告的登记。reportDate 不能早于发起日、不能晚于今天。 */
    public record ReportReq(@NotNull(message = "请选择报告类型") RecallReportKind kind,
                            @NotNull(message = "请填写报告日期") LocalDate reportDate,
                            @NotBlank(message = "请填写报告的部门") @Size(max = 100) String authority,
                            @Size(max = 100) String reportRef,
                            @Size(max = 500) String note) {
    }

    public record LiftReq(@NotBlank(message = "请填写解除停产的评估结论") @Size(max = 300) String reason,
                          @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ReportView(Long id, RecallReportKind kind, String kindLabel, LocalDate reportDate, String authority,
                             String reportRef, String note, String createdBy, LocalDateTime createdAt) {
    }

    /** 停产涉及的生产单：停产生效时列出还没完成的，另列确认过停产通知的。 */
    public record StopOrderView(Long moId, String moNo, String moTypeLabel, String factoryName, String statusLabel,
                                boolean oem, LocalDateTime ackedAt, String ackedBy, String ackNote,
                                com.cosmetic.scm.domain.StopNoticeMethod method, String methodLabel, String receiver, LocalDateTime notifiedAt) {
    }

    /** 登记线下停产通知。notifiedAt 是实际通知受托厂的时间。 */
    public record StopNoticeReq(@NotNull(message = "请选择通知方式") com.cosmetic.scm.domain.StopNoticeMethod method,
                                @NotBlank(message = "请填写受托厂接收通知的人") @Size(max = 100, message = "接收人最多 100 个字") String receiver,
                                @NotNull(message = "请填写通知时间") LocalDateTime notifiedAt,
                                @Size(max = 300, message = "说明最多 300 个字") String note) {
    }

    public record NotifyReq(@Size(max = 300) String note) {
    }

    public record CloseReq(@NotBlank(message = "请填写召回总结") @Size(max = 1000) String conclusion,
                           @NotBlank(message = "请输入签批密码") String password) {
    }

    public record NoticeView(Long id, Long customerId, String customerName, String channel, String contact,
                             BigDecimal shippedQty, BigDecimal recoveredQty, LocalDateTime notifiedAt,
                             String notifiedBy, String note,
                             BigDecimal returnedQty) {
    }

    public record RecallView(Long id, String recallNo, Long batchId, String batchNo, String itemName, String unit,
                             String batchStatusLabel, Long complaintId, String complaintNo, String reason,
                             CaseStatus status, String statusLabel, BigDecimal shippedQty, BigDecimal recoveredQty,
                             long notifiedCount, String conclusion, String openedByName, LocalDateTime openedAt,
                             String closedByName, LocalDateTime closedAt, List<NoticeView> notices,
                             BigDecimal returnedQty, boolean openingBatch,
                             String netContent, LocalDate expDate, boolean qualityIssue, boolean stopProduction, boolean stopActive,
                             LocalDateTime stopLiftedAt, String stopLiftedBy, String stopLiftReason,
                             List<ReportView> reports, List<StopOrderView> stopOrders, String disposition,
                             String recallLevel, String extraBatchNos, LocalDate reportDeadline) {
    }

    @Transactional(readOnly = true)
    public List<RecallView> list() {
        return toViews(recalls.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<RecallView> listAll() {
        return toViews(recalls.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<RecallView> open() {
        return toViews(recalls.findByStatus(CaseStatus.OPEN));
    }

    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public RecallView create(RecallReq req, AppUser signer) {
        // 先锁批次再查“是否已有进行中的召回”，否则同时发起会开出多个召回单。必须是事务里第一句：
        // MySQL 可重复读下，锁之前有过普通查询的话，后面的查询读不到别人刚提交的召回
        Batch b = batches.lockByBatchNo(req.batchNo() == null ? null : req.batchNo().trim())
                .orElseThrow(() -> BizException.notFound("批号 " + req.batchNo() + " "));
        Item item = lookup.item(b.getItemId());
        if (item.getItemType() != ItemType.FG) {
            throw new BizException("召回针对成品批次；物料问题请在批次追溯里冻结受影响批次");
        }
        if (recalls.existsByBatchIdAndStatus(b.getId(), CaseStatus.OPEN)) {
            throw new BizException("批次 " + b.getBatchNo() + " 已有进行中的召回");
        }
        Map<Long, BigDecimal> shippedByCustomer = shippedByCustomer(b.getId());
        // 期初批次上线前可能已经发出去了，发货记录不在系统里，不能因此拒绝召回
        if (shippedByCustomer.isEmpty() && b.getSourceType() != com.cosmetic.scm.domain.SourceType.OPEN) {
            throw new BizException("批次 " + b.getBatchNo() + " 还没有出库记录，在库冻结即可，无需召回");
        }
        Complaint complaint = null;
        if (req.complaintId() != null) {
            complaint = complaints.lockById(req.complaintId()).orElseThrow(() -> BizException.notFound("投诉"));
            if (complaint.getRecallId() != null) {
                throw new BizException("投诉 " + complaint.getComplaintNo() + " 已关联召回");
            }
            if (complaint.getBatchId() != null && !complaint.getBatchId().equals(b.getId())) {
                throw new BizException("投诉 " + complaint.getComplaintNo() + " 登记的批号与召回批号不一致");
            }
        }

        String level = blankToNull(req.recallLevel()) == null ? "LEVEL_2" : req.recallLevel().trim().toUpperCase();
        int deadlineDays = switch (level) {
            case "LEVEL_1" -> 1;
            case "LEVEL_2" -> 3;
            case "LEVEL_3" -> 7;
            default -> throw new BizException("不支持的召回级别：" + level + "（可选 LEVEL_1/LEVEL_2/LEVEL_3）");
        };
        List<Batch> extraBatches = new ArrayList<>();
        List<String> extraNos = new ArrayList<>();
        if (req.extraBatchNos() != null) {
            for (String raw : req.extraBatchNos()) {
                String bn = raw == null ? "" : raw.trim();
                if (bn.isEmpty() || bn.equals(b.getBatchNo()) || extraNos.contains(bn)) {
                    continue;
                }
                Batch eb = inventory.batchByNo(bn);
                extraBatches.add(eb);
                extraNos.add(eb.getBatchNo());
            }
        }
        LocalDate today = time.today();
        Recall r = new Recall();
        r.setRecallNo(docNo.next("RC", today));
        r.setBatchId(b.getId());
        r.setComplaintId(complaint == null ? null : complaint.getId());
        r.setReason(req.reason().trim());
        r.setItemId(item.getId());
        r.setQualityIssue(req.qualityIssue() == null || req.qualityIssue());
        r.setStopProduction(Boolean.TRUE.equals(req.stopProduction()));
        r.setRecallLevel(level);
        r.setExtraBatchNos(extraNos.isEmpty() ? null : String.join(",", extraNos));
        r.setReportDeadline(today.plusDays(deadlineDays));
        r.setStatus(CaseStatus.OPEN);
        r.setShippedQty(shippedByCustomer.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        r.setOpenedByName(signer.getDisplayName());
        r.setOpenedAt(time.now());
        recalls.save(r);
        shippedByCustomer.forEach((customerId, qty) -> {
            RecallNotice n = new RecallNotice();
            n.setRecallId(r.getId());
            n.setCustomerId(customerId);
            n.setShippedQty(qty);
            notices.save(n);
        });
        if (complaint != null) {
            complaint.setRecallId(r.getId());
            if (complaint.getBatchId() == null) {
                complaint.setBatchId(b.getId());
            }
        }

        // 冻结在库部分，防止继续出库；已冻结或不合格的保持原状
        String frozen = "";
        if (b.getStatus() != BatchStatus.FROZEN && b.getStatus() != BatchStatus.REJECTED) {
            b.setStatusBeforeFreeze(b.getStatus());
            b.setStatus(BatchStatus.FROZEN);
            b.setFreezeReason("召回 " + r.getRecallNo() + "：" + r.getReason());
            batches.save(b);
            frozen = "，批次已冻结";
        }
        for (Batch eb : extraBatches) {
            if (eb.getStatus() != BatchStatus.FROZEN && eb.getStatus() != BatchStatus.REJECTED) {
                eb.setStatusBeforeFreeze(eb.getStatus());
                eb.setStatus(BatchStatus.FROZEN);
                eb.setFreezeReason("多批次召回 " + r.getRecallNo() + "：" + r.getReason());
                batches.save(eb);
            }
        }
        String stop = "";
        if (r.isStopProduction()) {
            List<com.cosmetic.scm.production.MfgOrder> open = RecallStops.openOrders(mfgOrders, List.of(item));
            stop = "，停止生产" + (open.isEmpty() ? "（没有在做的生产单）"
                    : "（在做的生产单 " + open.stream().map(com.cosmetic.scm.production.MfgOrder::getMoNo).collect(Collectors.joining("、")) + "）");
        }
        audit.log("发起召回", r.getRecallNo(), item.getName() + " " + b.getBatchNo() + "，涉及 " + shippedByCustomer.size()
                + " 个客户共 " + plain(r.getShippedQty()) + frozen + stop + (r.isQualityIssue() ? "，因产品质量问题" : "，非产品质量问题")
                + "，签批人 " + signer.getDisplayName(), r.getReason());
        return single(r);
    }

    @Transactional
    public RecallView notify(Long noticeId, NotifyReq req) {
        RecallNotice n = notices.lockById(noticeId).orElseThrow(() -> BizException.notFound("召回通知"));
        Recall r = recall(n.getRecallId());
        if (r.getStatus() != CaseStatus.OPEN) {
            throw new BizException("召回 " + r.getRecallNo() + " 已关闭");
        }
        if (n.getNotifiedAt() != null) {
            throw new BizException("该客户已于 " + n.getNotifiedAt().toLocalDate() + " 通知");
        }
        n.setNotifiedAt(time.now());
        n.setNotifiedBy(currentUser.usernameOrSystem());
        n.setNote(req == null || req.note() == null || req.note().isBlank() ? null : req.note().trim());
        notices.save(n);
        audit.log("召回通知客户", r.getRecallNo(), lookup.partner(n.getCustomerId()).getName(), n.getNote());
        return single(r);
    }

    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public RecallView close(Long id, CloseReq req, AppUser signer) {
        Recall r = recall(id);
        if (r.getStatus() != CaseStatus.OPEN) {
            throw new BizException("召回 " + r.getRecallNo() + " 已关闭");
        }
        RecallView v = single(r);
        List<String> pending = v.notices().stream().filter(n -> n.notifiedAt() == null).map(NoticeView::customerName).toList();
        if (!pending.isEmpty()) {
            throw new BizException("还有客户未通知：" + String.join("、", pending));
        }
        if (r.isQualityIssue() && !reports.existsByRecallId(r.getId())) {
            throw new BizException("因产品质量问题的召回，关闭前要先登记向所在地省级药品监督管理部门的报告（召回计划或进展报告），关闭后再登记召回总结");
        }
        r.setStatus(CaseStatus.CLOSED);
        r.setConclusion(req.conclusion().trim());
        r.setClosedByName(signer.getDisplayName());
        r.setClosedAt(time.now());
        recalls.save(r);
        audit.log("关闭召回", r.getRecallNo(), "已回收 " + plain(v.recoveredQty()) + " / 在外 " + plain(v.shippedQty().subtract(v.returnedQty()))
                + "，签批人 " + signer.getDisplayName(), r.getConclusion());
        return single(r);
    }

    /** 登记向监管部门的报告。进行中、已关闭的召回都能登记，只增不改。 */
    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public RecallView addReport(Long id, ReportReq req) {
        Recall r = recall(id);
        LocalDate opened = r.getOpenedAt().toLocalDate();
        if (req.reportDate().isBefore(opened)) {
            throw new BizException("报告日期不能早于召回发起日 " + opened);
        }
        if (req.reportDate().isAfter(time.today())) {
            throw new BizException("报告日期不能晚于今天");
        }
        if (req.kind() == RecallReportKind.SUMMARY && r.getStatus() == CaseStatus.OPEN) {
            throw new BizException("召回总结在关闭召回以后登记；进行中的召回请登记召回计划或进展报告");
        }
        RecallReport x = new RecallReport();
        x.setRecallId(r.getId());
        x.setKind(req.kind());
        x.setReportDate(req.reportDate());
        x.setAuthority(req.authority().trim());
        x.setReportRef(blankToNull(req.reportRef()));
        x.setNote(blankToNull(req.note()));
        x.setCreatedBy(currentUser.usernameOrSystem());
        x.setCreatedAt(time.now());
        reports.save(x);
        audit.log("登记召回报告", r.getRecallNo(), req.kind().getLabel() + "，" + req.reportDate() + " 报告" + x.getAuthority()
                + (x.getReportRef() == null ? "" : "，回执 " + x.getReportRef()), x.getNote());
        return single(r);
    }

    /**
     * 受托厂没有在门户确认的，质量部门登记已经线下通知停产（谁、什么时间、用什么方式通知到的）。
     * 和门户确认一样先锁委托单（事务第一句），两边同时登记只成一条。
     */
    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public RecallView registerStopNotice(Long id, Long moId, StopNoticeReq req) {
        com.cosmetic.scm.production.MfgOrder mo = mfgOrders.lockById(moId).orElseThrow(() -> BizException.notFound("委托单"));
        Recall r = recalls.findById(id).orElseThrow(() -> BizException.notFound("召回"));
        if (!r.stopActive()) {
            throw new BizException("召回 " + r.getRecallNo() + " 没有生效中的停产，不用登记停产通知");
        }
        if (mo.getMoType() != com.cosmetic.scm.domain.MoType.OEM || !RecallStops.affects(lookup.item(r.getItemId()), mo) || !OPEN_MO.contains(mo.getStatus())) {
            throw new BizException(mo.getMoNo() + " 不是这次召回要停产的委托单");
        }
        if (req.method() == com.cosmetic.scm.domain.StopNoticeMethod.PORTAL) {
            throw new BizException("门户确认由受托厂自己操作，这里请选择线下通知的方式");
        }
        LocalDateTime at = req.notifiedAt().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        // 页面只精确到分钟，发起当分钟内通知的也算
        if (at.isBefore(r.getOpenedAt().truncatedTo(java.time.temporal.ChronoUnit.MINUTES))) {
            throw new BizException("通知时间不能早于召回发起时间");
        }
        if (at.isAfter(time.now())) {
            throw new BizException("通知时间不能晚于现在");
        }
        stopAcks.findByRecallIdAndMoId(r.getId(), mo.getId()).ifPresent(a -> {
            throw new BizException(mo.getMoNo() + " 的停产通知已经登记过（" + a.getMethod().getLabel() + "）");
        });
        RecallStopAck a = new RecallStopAck();
        a.setRecallId(r.getId());
        a.setMoId(mo.getId());
        a.setFactoryId(mo.getFactoryId());
        a.setMethod(req.method());
        a.setReceiver(req.receiver().trim());
        a.setNotifiedAt(at);
        a.setNote(blankToNull(req.note()));
        a.setAckedBy(currentUser.usernameOrSystem());
        a.setAckedAt(time.now());
        stopAcks.save(a);
        audit.log("登记线下停产通知", mo.getMoNo(), "召回 " + r.getRecallNo() + "，" + lookup.partner(mo.getFactoryId()).getName() + " " + a.getReceiver() + " 于 "
                + at.toString().replace('T', ' ') + " 收到（" + a.getMethod().getLabel() + "）", a.getNote());
        return single(r);
    }

    /** 质量安全负责人评估后解除停产（比如确认与召回原因无关、整改已完成）。召回关闭后停产自然结束，不用解除。 */
    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public RecallView liftStop(Long id, LiftReq req, AppUser signer) {
        Recall r = recall(id);
        if (!r.stopActive()) {
            throw new BizException("召回 " + r.getRecallNo() + (r.getStatus() != CaseStatus.OPEN ? " 已关闭，停产已经结束"
                    : !r.isStopProduction() ? " 发起时没有选择停止生产" : " 已于 " + r.getStopLiftedAt().toLocalDate() + " 解除停产"));
        }
        r.setStopLiftedAt(time.now());
        r.setStopLiftedBy(signer.getDisplayName());
        r.setStopLiftReason(req.reason().trim());
        recalls.save(r);
        audit.log("解除召回停产", r.getRecallNo(), lookup.item(r.getItemId()).getName() + "，签批人 " + signer.getDisplayName(), r.getStopLiftReason());
        return single(r);
    }

    private static final List<com.cosmetic.scm.domain.MoStatus> OPEN_MO = List.of(com.cosmetic.scm.domain.MoStatus.PLANNED,
            com.cosmetic.scm.domain.MoStatus.ISSUED);

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** 总览待办：因质量问题、进行中还没报告的，和近 180 天关闭、还没登记召回总结的。 */
    public record ReportGap(Recall recall, String itemName, String batchNo, boolean closed) {
    }

    @Transactional(readOnly = true)
    public List<ReportGap> reportGaps() {
        List<Recall> list = new ArrayList<>(recalls.findOpenUnreported());
        List<Recall> closed = recalls.findClosedWithoutSummary(time.today().minusDays(REPORT_TODO_DAYS).atStartOfDay());
        list.addAll(closed);
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(Recall::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        return list.stream().map(r -> new ReportGap(r, lookup.item(bm.get(r.getBatchId()).getItemId()).getName(), bm.get(r.getBatchId()).getBatchNo(),
                r.getStatus() == CaseStatus.CLOSED)).toList();
    }

    /** 总览待办和自查：停产生效中、受托厂还没确认停产通知的委托单。 */
    public record PendingAck(Recall recall, com.cosmetic.scm.production.MfgOrder order, String itemName, String factoryName) {
    }

    @Transactional(readOnly = true)
    public List<PendingAck> pendingAcks() {
        return pendingAcks(recalls, stopAcks, mfgOrders, lookup.itemMap(), lookup.partnerMap());
    }

    /** 静态版本：GmpEvidenceService 只读仓库，不注入本服务。 */
    public static List<PendingAck> pendingAcks(RecallRepository recalls, RecallStopAckRepository stopAcks,
                                               com.cosmetic.scm.production.MfgOrderRepository mfgOrders, Map<Long, Item> items, Map<Long, Partner> partners) {
        List<Recall> stops = recalls.findAllActiveStops();
        if (stops.isEmpty()) {
            return List.of();
        }
        List<com.cosmetic.scm.production.MfgOrder> open = RecallStops.openOrders(mfgOrders,
                stops.stream().map(Recall::getItemId).distinct().map(items::get).filter(java.util.Objects::nonNull).toList()).stream()
                .filter(m -> m.getMoType() == com.cosmetic.scm.domain.MoType.OEM).toList();
        if (open.isEmpty()) {
            return List.of();
        }
        java.util.Set<String> acked = stopAcks.findByRecallIdIn(stops.stream().map(Recall::getId).toList()).stream()
                .map(a -> a.getRecallId() + "/" + a.getMoId()).collect(Collectors.toSet());
        List<PendingAck> out = new ArrayList<>();
        for (Recall r : stops) {
            for (com.cosmetic.scm.production.MfgOrder m : open) {
                if (RecallStops.affects(items.get(r.getItemId()), m) && !acked.contains(r.getId() + "/" + m.getId())) {
                    Item i = items.get(m.getFgItemId());
                    Partner f = partners.get(m.getFactoryId());
                    out.add(new PendingAck(r, m, i == null ? "" : i.getName(), f == null ? "" : f.getName()));
                }
            }
        }
        return out;
    }

    /** 已关闭召回的“还没登记召回总结”只提醒这么多天内关闭的，V64 以前关闭的老召回不进待办。 */
    static final int REPORT_TODO_DAYS = 180;

    private Recall recall(Long id) {
        return recalls.lockById(id).orElseThrow(() -> BizException.notFound("召回"));
    }

    /** 批次按客户汇总的出库量，保持出库先后顺序。 */
    private Map<Long, BigDecimal> shippedByCustomer(Long batchId) {
        List<SoAllocation> allocs = allocations.findByBatchIdIn(List.of(batchId));
        Map<Long, SalesOrder> sos = salesOrders.findAllById(allocs.stream().map(SoAllocation::getSoId).distinct().toList())
                .stream().collect(Collectors.toMap(SalesOrder::getId, Function.identity()));
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        allocs.stream().sorted((a, c) -> a.getId().compareTo(c.getId()))
                .forEach(a -> out.merge(sos.get(a.getSoId()).getCustomerId(), a.getQty(), BigDecimal::add));
        return out;
    }

    private RecallView single(Recall r) {
        return toViews(List.of(r)).get(0);
    }

    private List<RecallView> toViews(List<Recall> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<Long> ids = list.stream().map(Recall::getId).toList();
        Map<Long, List<RecallNotice>> nm = notices.findByRecallIdIn(ids).stream()
                .sorted((a, c) -> a.getId().compareTo(c.getId()))
                .collect(Collectors.groupingBy(RecallNotice::getRecallId));
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(Recall::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, String> complaintNos = complaints.findAllById(list.stream().map(Recall::getComplaintId)
                        .filter(java.util.Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(Complaint::getId, Complaint::getComplaintNo));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<Long, List<RecallReport>> rpm = reports.findByRecallIdInOrderByReportDateAscIdAsc(ids).stream()
                .collect(Collectors.groupingBy(RecallReport::getRecallId));
        Map<Long, List<RecallStopAck>> am = stopAcks.findByRecallIdIn(ids).stream().collect(Collectors.groupingBy(RecallStopAck::getRecallId));
        List<Long> stopItems = list.stream().filter(Recall::stopActive).map(Recall::getItemId).distinct().toList();
        List<com.cosmetic.scm.production.MfgOrder> stopped = RecallStops.openOrders(mfgOrders, stopItems.stream().map(im::get).toList());
        Map<Long, List<com.cosmetic.scm.production.MfgOrder>> openMo = stopItems.stream()
                .collect(Collectors.toMap(id -> id, id -> stopped.stream().filter(m -> RecallStops.affects(im.get(id), m)).toList()));
        Map<Long, com.cosmetic.scm.production.MfgOrder> ackedMo = am.isEmpty() ? Map.of()
                : mfgOrders.findAllById(am.values().stream().flatMap(List::stream).map(RecallStopAck::getMoId).distinct().toList()).stream()
                        .collect(Collectors.toMap(com.cosmetic.scm.production.MfgOrder::getId, Function.identity()));
        Map<Long, String> dispositions = dispositionsOf(list);

        List<RecallView> out = new ArrayList<>();
        for (Recall r : list) {
            Batch b = bm.get(r.getBatchId());
            Item i = im.get(b.getItemId());
            Map<Long, BigDecimal> recovered = recoveredByCustomer(r);
            Map<Long, BigDecimal> returned = returnedOutsideRecall(r);
            List<NoticeView> nv = nm.getOrDefault(r.getId(), List.of()).stream().map(n -> {
                Partner c = pm.get(n.getCustomerId());
                return new NoticeView(n.getId(), c.getId(), c.getName(), c.getChannel(), c.getContact(), n.getShippedQty(),
                        recovered.getOrDefault(c.getId(), BigDecimal.ZERO), n.getNotifiedAt(), n.getNotifiedBy(), n.getNote(),
                        returned.getOrDefault(c.getId(), BigDecimal.ZERO));
            }).toList();
            BigDecimal recoveredTotal = recovered.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            out.add(new RecallView(r.getId(), r.getRecallNo(), b.getId(), b.getBatchNo(), i.getName(), i.getUnit(),
                    b.getStatus().getLabel(), r.getComplaintId(), complaintNos.get(r.getComplaintId()), r.getReason(),
                    r.getStatus(), r.getStatus().getLabel(), r.getShippedQty(), recoveredTotal,
                    nv.stream().filter(n -> n.notifiedAt() != null).count(), r.getConclusion(), r.getOpenedByName(),
                    r.getOpenedAt(), r.getClosedByName(), r.getClosedAt(), nv,
                    returned.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add),
                    b.getSourceType() == com.cosmetic.scm.domain.SourceType.OPEN,
                    com.cosmetic.scm.sales.SalesRecordService.netContentOf(i), b.getExpDate(), r.isQualityIssue(), r.isStopProduction(), r.stopActive(),
                    r.getStopLiftedAt(), r.getStopLiftedBy(), r.getStopLiftReason(),
                    rpm.getOrDefault(r.getId(), List.of()).stream().map(x -> new ReportView(x.getId(), x.getKind(), x.getKind().getLabel(),
                            x.getReportDate(), x.getAuthority(), x.getReportRef(), x.getNote(), x.getCreatedBy(), x.getCreatedAt())).toList(),
                    stopOrders(r, openMo.getOrDefault(r.getItemId(), List.of()), am.getOrDefault(r.getId(), List.of()), ackedMo, pm),
                    dispositions.get(r.getId()), r.getRecallLevel(), r.getExtraBatchNos(), r.getReportDeadline()));
        }
        return out;
    }

    private List<StopOrderView> stopOrders(Recall r, List<com.cosmetic.scm.production.MfgOrder> open, List<RecallStopAck> acks,
                                           Map<Long, com.cosmetic.scm.production.MfgOrder> ackedMo, Map<Long, Partner> pm) {
        Map<Long, RecallStopAck> byMo = acks.stream().collect(Collectors.toMap(RecallStopAck::getMoId, Function.identity(), (a, c) -> a));
        Map<Long, com.cosmetic.scm.production.MfgOrder> mos = new LinkedHashMap<>();
        if (r.stopActive()) {
            open.forEach(m -> mos.put(m.getId(), m));
        }
        acks.forEach(a -> mos.putIfAbsent(a.getMoId(), ackedMo.get(a.getMoId())));
        List<StopOrderView> out = new ArrayList<>();
        for (com.cosmetic.scm.production.MfgOrder m : mos.values()) {
            if (m == null) continue;
            RecallStopAck a = byMo.get(m.getId());
            Partner f = pm.get(m.getFactoryId());
            out.add(new StopOrderView(m.getId(), m.getMoNo(), m.getMoType().getLabel(), f == null ? "" : f.getName(), m.getStatus().getLabel(),
                    m.getMoType() == com.cosmetic.scm.domain.MoType.OEM, a == null ? null : a.getAckedAt(), a == null ? null : a.getAckedBy(),
                    a == null ? null : a.getNote(), a == null ? null : a.getMethod(), a == null ? null : a.getMethod().getLabel(),
                    a == null ? null : a.getReceiver(), a == null ? null : a.getNotifiedAt()));
        }
        return out;
    }

    /** 召回回收的处理结果：按退货处置汇总（如“报废 30、待处置 5”）。 */
    private Map<Long, String> dispositionsOf(List<Recall> list) {
        Map<Long, Recall> byId = list.stream().collect(Collectors.toMap(Recall::getId, Function.identity()));
        List<SalesReturn> rs = returns.findByRecallIdIn(byId.keySet());
        if (rs.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> recallOf = rs.stream().collect(Collectors.toMap(SalesReturn::getId, SalesReturn::getRecallId));
        Map<Long, Map<com.cosmetic.scm.domain.ReturnDisposition, BigDecimal>> sum = new LinkedHashMap<>();
        for (SalesReturnLine l : returnLines.findByReturnIdIn(recallOf.keySet())) {
            Long rid = recallOf.get(l.getReturnId());
            if (!l.getBatchId().equals(byId.get(rid).getBatchId())) continue;
            sum.computeIfAbsent(rid, k -> new java.util.EnumMap<>(com.cosmetic.scm.domain.ReturnDisposition.class))
                    .merge(l.getDisposition(), l.getQty(), BigDecimal::add);
        }
        Map<Long, String> out = new LinkedHashMap<>();
        sum.forEach((rid, m) -> out.put(rid, m.entrySet().stream().map(e -> e.getKey().getLabel() + " " + plain(e.getValue()))
                .collect(Collectors.joining("、"))));
        return out;
    }

    /** 不是这次召回回收的退货（普通退货、转可售后可能再发给别人）。发出量减去它才是还在外面的量，否则回收率永远到不了 100%。 */
    private Map<Long, BigDecimal> returnedOutsideRecall(Recall r) {
        List<SalesReturnLine> lines = returnLines.findByBatchIdIn(List.of(r.getBatchId()));
        if (lines.isEmpty()) {
            return Map.of();
        }
        Map<Long, SalesReturn> rm = returns.findAllById(lines.stream().map(SalesReturnLine::getReturnId).distinct().toList()).stream()
                .collect(Collectors.toMap(SalesReturn::getId, Function.identity()));
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (SalesReturnLine l : lines) {
            SalesReturn sr = rm.get(l.getReturnId());
            if (!r.getId().equals(sr.getRecallId())) {
                out.merge(sr.getCustomerId(), l.getQty(), BigDecimal::add);
            }
        }
        return out;
    }

    private Map<Long, BigDecimal> recoveredByCustomer(Recall r) {
        List<SalesReturn> rs = returns.findByRecallId(r.getId());
        if (rs.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> customerOf = rs.stream().collect(Collectors.toMap(SalesReturn::getId, SalesReturn::getCustomerId));
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (SalesReturnLine l : returnLines.findByReturnIdIn(customerOf.keySet())) {
            if (l.getBatchId().equals(r.getBatchId())) {
                out.merge(customerOf.get(l.getReturnId()), l.getQty(), BigDecimal::add);
            }
        }
        return out;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
