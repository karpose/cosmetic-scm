package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.DeliveryRule;
import com.cosmetic.scm.domain.rules.OemOrderRule;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.oemportal.OemProgress;
import com.cosmetic.scm.oemportal.OemProgressRepository;
import com.cosmetic.scm.oemportal.OemReport;
import com.cosmetic.scm.oemportal.OemReportRepository;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：等审批的委托单、返工单和变更、受托厂提了异议没处理的、下单几天还没接单的，做好的料体快到使用期限还没灌装的，承诺的交期没回复、已过或晚于计划的，申报退回后没重报的。 */
@Component
@Order(916)
@RequiredArgsConstructor
public class OemOrderTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("MO_APPROVAL", Set.of(Role.PRODUCTION)),
            Map.entry("MO_REWORK_APPROVAL", Set.of(Role.QA, Role.QSO)),
            Map.entry("MO_CHANGE", Set.of(Role.PRODUCTION)),
            Map.entry("MO_FACTORY_DISPUTE", Set.of(Role.PRODUCTION)),
            Map.entry("MO_FACTORY_REPLY", Set.of(Role.PRODUCTION)),
            Map.entry("MO_FACTORY_PROMISE", Set.of(Role.PRODUCTION)),
            Map.entry("OEM_REPORT_RETURNED", Set.of(Role.PRODUCTION)),
            Map.entry("BULK_USE_BY", Set.of(Role.PRODUCTION, Role.QA)),
            Map.entry("OEM_FIRST_ARTICLE", Set.of(Role.QA, Role.QSO)),
            Map.entry("OEM_SHIPMENT_IN_TRANSIT", Set.of(Role.WAREHOUSE, Role.PRODUCTION)),
            Map.entry("OEM_DISPOSAL_REQ", Set.of(Role.WAREHOUSE, Role.QA, Role.PRODUCTION)));
    /** 料体离使用期限还有这么多天就提醒安排灌装。 */
    private static final int USE_BY_DAYS = 7;
    private static final String ROUTE = "/production?tab=orders";
    private static final String EXEC_ROUTE = "/production?tab=oem-exec";

    private final MfgOrderRepository orders;
    private final MoChangeRepository changes;
    private final MoFactoryReplyRepository replies;
    private final OemReportRepository reports;
    private final OemProgressRepository progress;
    private final OemExecutionService oemExecution;
    private final com.cosmetic.scm.inventory.BatchRepository batches;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        List<MfgOrder> open = orders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED));
        Map<Long, MfgOrder> byId = open.stream().collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        open.stream().filter(m -> m.getApprovalStatus() == PoApproval.PENDING).forEach(m -> out.add(m.rework()
                ? new Todo("MO_REWORK_APPROVAL", "返工单待质量部门批准", "warn", m.getMoNo() + " " + lookup.item(m.getFgItemId()).getName(), m.getMoNo(),
                        "下单人 " + m.getCreatedBy() + "，控制文件 " + m.getReworkDocNo(), ROUTE)
                : new Todo("MO_APPROVAL", "委托单待审批", "warn",
                m.getMoNo() + " " + lookup.item(m.getFgItemId()).getName(), m.getMoNo(), m.getApprovalReason() + "，下单人 " + m.getCreatedBy(), ROUTE)));
        changes.findByStatusOrderById(PoChangeStatus.PENDING).stream().filter(c -> byId.containsKey(c.getMoId())).forEach(c -> {
            MfgOrder m = byId.get(c.getMoId());
            out.add(new Todo("MO_CHANGE", "委托单变更待审批", "warn", m.getMoNo() + " " + lookup.item(m.getFgItemId()).getName(), m.getMoNo(),
                    c.text() + "，申请人 " + c.getRequestedBy(), ROUTE));
        });
        List<MfgOrder> sent = open.stream().filter(m -> m.getMoType() == MoType.OEM && m.visibleToFactory()).toList();
        List<Long> sentIds = sent.stream().map(MfgOrder::getId).toList();
        Map<Long, MoFactoryReply> latest = replies.latest(sentIds);
        Map<Long, OemReport> lastReport = sentIds.isEmpty() ? Map.of()
                : reports.findByMoIdInOrderByIdAsc(sentIds).stream().collect(Collectors.toMap(OemReport::getMoId, Function.identity(), (a, b) -> b));
        Map<Long, OemProgress> delayed = sentIds.isEmpty() ? Map.of() : progress.findByMoIdInOrderByIdAsc(sentIds).stream()
                .filter(p -> p.getDelayCause() != null).collect(Collectors.toMap(OemProgress::getMoId, Function.identity(), (a, b) -> b));
        LocalDate today = time.today();
        bulkUseBy(today, out);
        for (MfgOrder m : sent) {
            MoFactoryReply last = latest.get(m.getId());
            OemOrderRule.ReplyState state = MoFactoryReply.state(m, last);
            String title = m.getMoNo() + " " + lookup.partner(m.getFactoryId()).getName();
            if (state == OemOrderRule.ReplyState.DISPUTED) {
                out.add(new Todo("MO_FACTORY_DISPUTE", "受托厂对委托单有异议", "bad", title, m.getMoNo(), last.getNote(), ROUTE));
            } else if (state != OemOrderRule.ReplyState.CONFIRMED) {
                LocalDate since = state == OemOrderRule.ReplyState.ANSWERED ? last.getHandledAt().toLocalDate() : m.sentAt().toLocalDate();
                if (OemOrderRule.replyOverdue(since, today)) {
                    out.add(new Todo("MO_FACTORY_REPLY", "受托厂还没接单", "warn", title, m.getMoNo(),
                            (m.getRevisionNo() > 1 ? "第 " + m.getRevisionNo() + " 版" : "") + since + " 起等受托厂确认；不用门户的请登记线下确认", ROUTE));
                }
            }
            OemReport report = lastReport.get(m.getId());
            if (report != null && report.getStatus() == OemReportStatus.RETURNED && OemOrderRule.replyOverdue(report.getReviewedAt().toLocalDate(), today)) {
                out.add(new Todo("OEM_REPORT_RETURNED", "申报退回后还没重报", "warn", title, m.getMoNo(), report.getReviewedAt().toLocalDate() + " 退回：" + report.getReviewNote(), ROUTE));
            }
            // 已经申报、等品牌方确认入库的不再催交期
            if (report == null || report.getStatus() != OemReportStatus.SUBMITTED) {
                promise(m, state == OemOrderRule.ReplyState.CONFIRMED ? last.getCreatedAt().toLocalDate() : null, delayed.get(m.getId()), title, today, out);
            }
        }
        for (OemExecutionService.FirstArticleView fa : oemExecution.pendingFirstArticles()) {
            out.add(new Todo("OEM_FIRST_ARTICLE", "受托厂首件确认待审核", "warn", fa.factoryName() + " " + fa.fgName(), fa.checkNo(),
                    "委托单 " + fa.moNo() + "，抽检 " + fa.sampleQty() + "，" + fa.submittedBy() + " 提交", EXEC_ROUTE));
        }
        for (OemExecutionService.ShipmentView s : oemExecution.inTransitShipments()) {
            out.add(new Todo("OEM_SHIPMENT_IN_TRANSIT", "委外成品在途待签收", "warn", s.factoryName() + " " + s.fgName(), s.shipNo(),
                    "委托单 " + s.moNo() + "，发货 " + s.shipQty() + "，" + s.carrier() + " " + s.trackingNo(), EXEC_ROUTE));
        }
        for (OemExecutionService.DisposalRequestView d : oemExecution.pendingDisposalRequests()) {
            out.add(new Todo("OEM_DISPOSAL_REQ", "受托厂余料处理申请待审批", "warn", d.factoryName() + " " + d.itemName(), d.requestNo(),
                    d.kindLabel() + "，批次 " + d.batchNo() + "，原因：" + d.reason(), EXEC_ROUTE));
        }
        return out;
    }

    private static void promise(MfgOrder m, LocalDate confirmedOn, OemProgress delay, String title, LocalDate today, List<Todo> out) {
        String label;
        String level;
        String detail;
        switch (DeliveryRule.promise(m.getPlannedDate(), m.getPromisedDate(), today)) {
            case MISSING -> {
                if (confirmedOn == null || !OemOrderRule.replyOverdue(confirmedOn, today)) {
                    return;
                }
                label = "受托厂还没回复交期";
                level = "warn";
                detail = confirmedOn + " 接单，计划 " + m.getPlannedDate() + "；不用门户的请登记它答复的交期";
            }
            case PASSED -> {
                if (DeliveryRule.daysLate(m.getPlannedDate(), today) > 0) {
                    return; // 计划日期也过了的，已经在“待完工”里提醒
                }
                label = "受托厂承诺的交期已过";
                level = "bad";
                detail = "承诺 " + m.getPromisedDate() + "，计划 " + m.getPlannedDate() + "，还没完工";
            }
            case LATE -> {
                label = "受托厂交期晚于计划";
                level = DeliveryRule.onTime(m.getPlannedDate(), m.getPromisedDate()) ? "warn" : "bad";
                detail = "计划 " + m.getPlannedDate() + "，承诺 " + m.getPromisedDate() + "，晚 " + DeliveryRule.daysLate(m.getPlannedDate(), m.getPromisedDate()) + " 天"
                        + (delay == null ? "" : "；" + delay.getDelayCause().getLabel() + "：" + delay.getNote());
            }
            default -> {
                return;
            }
        }
        out.add(new Todo("MO_FACTORY_PROMISE", label, level, title, m.getMoNo(), detail, ROUTE));
    }

    /** 料体过了使用期限没灌装的要按不合格品处理（GMP 第四十四条第二款），已过期的在“物料已过期”里。 */
    private void bulkUseBy(LocalDate today, List<Todo> out) {
        for (BatchStatus st : List.of(BatchStatus.RELEASED, BatchStatus.QUARANTINE)) {
            for (Batch b : batches.findInStockByStatusAndItemType(st, ItemType.SF)) {
                if (b.getExpDate() == null || b.getExpDate().isAfter(today.plusDays(USE_BY_DAYS)) || st == BatchStatus.RELEASED && b.getExpDate().isBefore(today)) {
                    continue;
                }
                boolean expired = b.getExpDate().isBefore(today);
                out.add(new Todo("BULK_USE_BY", expired ? "料体已过使用期限" : "料体快到使用期限", expired ? "bad" : "warn", lookup.item(b.getItemId()).getName(), b.getBatchNo(),
                        "使用期限到 " + b.getExpDate() + "，" + (expired ? "请质量部门判不合格" : st == BatchStatus.QUARANTINE ? "还没检验放行" : "请安排灌装") + "；过期没灌装的要按不合格品处理",
                        expired || st == BatchStatus.QUARANTINE ? "/quality" : ROUTE));
            }
        }
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
