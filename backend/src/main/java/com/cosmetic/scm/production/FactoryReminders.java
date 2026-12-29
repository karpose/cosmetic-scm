package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.OemReportStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.StatementStatus;
import com.cosmetic.scm.domain.rules.DeliveryRule;
import com.cosmetic.scm.domain.rules.OemOrderRule.ReplyState;
import com.cosmetic.scm.domain.rules.SupplySpecRule;
import com.cosmetic.scm.master.BomLineRepository;
import com.cosmetic.scm.master.BomRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.MasterService;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.notify.PortalReminder;
import com.cosmetic.scm.oemportal.OemReport;
import com.cosmetic.scm.oemportal.OemReportRepository;
import com.cosmetic.scm.oemsupply.OemResultAck;
import com.cosmetic.scm.oemsupply.OemResultAckRepository;
import com.cosmetic.scm.oemsupply.OemSpecAckRepository;
import com.cosmetic.scm.oemsupply.SuppliedBatches;
import com.cosmetic.scm.oemsupply.SuppliedMaterials;
import com.cosmetic.scm.plm.FormulaLineRepository;
import com.cosmetic.scm.quality.QualitySpecRepository;
import com.cosmetic.scm.recall.Recall;
import com.cosmetic.scm.recall.RecallRepository;
import com.cosmetic.scm.recall.RecallStopAck;
import com.cosmetic.scm.recall.RecallStopAckRepository;
import com.cosmetic.scm.settlement.SupplierStatement;
import com.cosmetic.scm.settlement.SupplierStatementRepository;

import org.springframework.stereotype.Component;

/**
 * 每天发给受托厂门户账号的提醒：接单、交期、申报退回、停产通知、来料签收、验收标准和结果、盘点、退回的成品、扣款、对账单。
 * 只有本厂的单号和要办的事，不带金额、配方用量和品牌方内部原因。
 */
@Component
@RequiredArgsConstructor
public class FactoryReminders implements PortalReminder {

    private static final String ROUTE = "/portal/oem";

    private final MfgOrderRepository orders;
    private final MfgIssueRepository issues;
    private final MoFactoryReplyRepository replies;
    private final OemReportRepository reports;
    private final OemReceiptService receipts;
    private final OemMaterialService material;
    private final FormulaLineRepository formulaLines;
    private final BomRepository boms;
    private final BomLineRepository bomLines;
    private final QualitySpecRepository specs;
    private final OemSpecAckRepository specAcks;
    private final OemResultAckRepository resultAcks;
    private final RecallRepository recalls;
    private final RecallStopAckRepository stopAcks;
    private final SupplierStatementRepository statements;
    private final com.cosmetic.scm.settlement.OemChargeRepository charges;
    private final com.cosmetic.scm.supplierreturn.SupplierReturnRepository returns;
    private final OemFirstArticleRepository firstArticles;
    private final OemPerfSnapshotRepository perfSnapshots;
    private final com.cosmetic.scm.oemsupervision.OemSupervisionRepository supervisions;
    private final com.cosmetic.scm.oemsupervision.OemSupervisionFindingRepository supervisionFindings;
    private final com.cosmetic.scm.oemcontract.OemContractRepository oemContracts;
    private final com.cosmetic.scm.oemcontract.OemContractProductRepository oemContractProducts;
    private final com.cosmetic.scm.plm.LabelArtworkRepository labelArtworks;
    private final com.cosmetic.scm.oemsupply.OemArtworkAckRepository artworkAcks;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public Role role() {
        return Role.OEM_PORTAL;
    }

    @Override
    public String subject() {
        return "委托生产提醒";
    }

    @Override
    public String portal() {
        return "受托厂门户";
    }

    @Override
    public List<Todo> items(Long factoryId) {
        LocalDate today = time.today();
        List<Todo> out = new ArrayList<>();
        List<MfgOrder> open = orders.findByFactoryIdAndMoTypeAndStatusIn(factoryId, MoType.OEM, List.of(MoStatus.PLANNED, MoStatus.ISSUED)).stream()
                .filter(MfgOrder::visibleToFactory).toList();
        license(factoryId, today, out);
        if (!open.isEmpty()) {
            stops(open, out);
            progress(open, today, out);
            standards(factoryId, open, out);
        }
        receipts.waiting(factoryId).stream().collect(Collectors.groupingBy(OemReceiptService.Waiting::moNo, java.util.TreeMap::new, Collectors.counting()))
                .forEach((moNo, n) -> out.add(todo("OEM_RECEIPT", "来料待签收", "warn", "委托单", moNo, n + " 批来料还没签收")));
        material.sites().stream().filter(s -> factoryId.equals(s.factoryId()) && s.countDue())
                .forEach(s -> out.add(todo("OEM_COUNT", "寄存物料待盘点", "warn", "寄存仓", s.warehouseName(), "应在 " + s.nextCountOn() + " 前盘点，并在门户提交")));
        returns.findAwaitingReceipt(factoryId, com.cosmetic.scm.domain.SupplierReturnStatus.DONE)
                .forEach(r -> out.add(todo("OEM_RETURN", "退回的成品待签收", "warn", "退货单", r.getReturnNo(), "收到后请在门户确认")));
        charges.findByFactoryIdAndStatusOrderById(factoryId, com.cosmetic.scm.domain.ChargeStatus.PENDING)
                .forEach(c -> out.add(todo("OEM_CHARGE", "扣款待确认", "warn", "扣款", c.getChargeNo(), "请在门户核对，确认或提出异议")));
        statements(factoryId, out);
        v112Reminders(factoryId, open, today, out);
        return out;
    }

    private void v112Reminders(Long factoryId, List<MfgOrder> open, LocalDate today, List<Todo> out) {
        firstArticles.findByFactoryIdAndStatusOrderByIdDesc(factoryId, "REJECTED")
                .forEach(fa -> out.add(todo("OEM_FIRST_ARTICLE", "首件确认被驳回，待整改重提", "bad", "首件确认", fa.getCheckNo(), "请查看驳回意见，整改后重新提交首件")));
        perfSnapshots.findByFactoryIdAndPublishedToOemTrueOrderByIdDesc(factoryId).stream()
                .filter(s -> s.getOemAckedAt() == null)
                .forEach(s -> out.add(todo("OEM_PERF_NOTICE", "绩效改进通报待确认", "warn", "绩效通报", s.getPeriodLabel(), "请查看绩效考核结果并提交改进计划")));
        var sups = supervisions.findByFactoryIdAndStatusInOrderBySupervisedOnDescIdDesc(factoryId,
                List.of(com.cosmetic.scm.domain.SupervisionStatus.SUBMITTED, com.cosmetic.scm.domain.SupervisionStatus.CONFIRMED));
        if (!sups.isEmpty()) {
            var bySup = supervisionFindings.findBySupervisionIdInOrderBySupervisionIdAscSeqAsc(sups.stream().map(com.cosmetic.scm.oemsupervision.OemSupervision::getId).toList())
                    .stream().filter(f -> f.getOemRepliedAt() == null)
                    .collect(Collectors.groupingBy(com.cosmetic.scm.oemsupervision.OemSupervisionFinding::getSupervisionId, Collectors.counting()));
            for (var s : sups) {
                long cnt = bySup.getOrDefault(s.getId(), 0L);
                if (cnt > 0) {
                    out.add(todo("OEM_SUPERVISION_REPLY", "监督发现项待回复整改", "warn", "监督记录", s.getSupervisionNo(), cnt + " 项监督发现待填写整改措施"));
                }
            }
        }
        Set<Long> fgIds = new HashSet<>();
        open.forEach(m -> fgIds.add(m.getFgItemId()));
        var activeContracts = oemContracts.findByFactoryIdInAndStatusIn(List.of(factoryId), List.of(com.cosmetic.scm.domain.ContractStatus.ACTIVE)).stream()
                .filter(c -> c.getValidTo() == null || !today.isAfter(c.getValidTo()))
                .map(com.cosmetic.scm.oemcontract.OemContract::getId).toList();
        if (!activeContracts.isEmpty()) {
            oemContractProducts.findByContractIdIn(activeContracts).forEach(p -> fgIds.add(p.getFgItemId()));
        }
        if (!fgIds.isEmpty()) {
            var arts = labelArtworks.findByFgItemIdInAndStatus(fgIds, com.cosmetic.scm.domain.ArtworkStatus.APPROVED);
            if (!arts.isEmpty()) {
                Set<Long> acked = artworkAcks.findByFactoryIdAndArtworkIdIn(factoryId, arts.stream().map(com.cosmetic.scm.plm.LabelArtwork::getId).toList()).stream()
                        .map(com.cosmetic.scm.oemsupply.OemArtworkAck::getArtworkId).collect(Collectors.toSet());
                long pending = arts.stream().filter(a -> !acked.contains(a.getId())).count();
                if (pending > 0) {
                    out.add(todo("OEM_ARTWORK_ACK", "新版标签设计稿待签收确认", "warn", "标签设计稿", pending + " 份设计稿", "请在门户下载最新版设计稿并确认签收"));
                }
            }
        }
    }

    private void license(Long factoryId, LocalDate today, List<Todo> out) {
        Partner f = lookup.partner(factoryId);
        LocalDate expiry = f.getLicenseExpiry();
        if (expiry != null && !expiry.isAfter(today.plusDays(MasterService.LICENSE_WARN_DAYS))) {
            boolean expired = expiry.isBefore(today);
            out.add(todo("OEM_LICENSE", expired ? "生产许可证已过期" : "生产许可证快到期", expired ? "bad" : "warn", f.getName(),
                    f.getLicenseNo() == null ? "—" : f.getLicenseNo(), "有效期至 " + expiry + "，请把新证发给品牌方"));
        }
    }

    private void stops(List<MfgOrder> open, List<Todo> out) {
        List<Recall> active = recalls.findAllActiveStops();
        if (active.isEmpty()) {
            return;
        }
        Set<String> acked = stopAcks.findByRecallIdIn(active.stream().map(Recall::getId).toList()).stream()
                .map((RecallStopAck a) -> a.getRecallId() + "/" + a.getMoId()).collect(Collectors.toSet());
        Map<Long, com.cosmetic.scm.master.Item> im = lookup.itemMap();
        for (MfgOrder m : open) {
            for (Recall r : active) {
                if (com.cosmetic.scm.recall.RecallStops.affects(im.get(r.getItemId()), m) && !acked.contains(r.getId() + "/" + m.getId())) {
                    out.add(todo("OEM_STOP", "停产通知待确认", "bad", "委托单", m.getMoNo(), "这个产品正在召回（" + r.getRecallNo() + "），请停止生产，并在门户确认收到"));
                }
            }
        }
    }

    private void progress(List<MfgOrder> open, LocalDate today, List<Todo> out) {
        List<Long> ids = open.stream().map(MfgOrder::getId).toList();
        Map<Long, MoFactoryReply> latest = replies.latest(ids);
        Map<Long, OemReport> lastReport = reports.findByMoIdInOrderByIdAsc(ids).stream().collect(Collectors.toMap(OemReport::getMoId, r -> r, (a, b) -> b));
        for (MfgOrder m : open) {
            OemReport report = lastReport.get(m.getId());
            if (report != null && report.getStatus() == OemReportStatus.RETURNED) {
                out.add(todo("OEM_REPORT", "完工申报被退回", "bad", "委托单", m.getMoNo(), "请在门户查看退回原因，修改后重新申报"));
            }
            ReplyState state = MoFactoryReply.state(m, latest.get(m.getId()));
            if (state == ReplyState.WAITING) {
                out.add(m.getRevisionNo() > 1
                        ? todo("OEM_ORDER", "委托单有变更，待确认", "warn", "委托单", m.getMoNo(), "已改为第 " + m.getRevisionNo() + " 版，请重新接单或提出异议")
                        : todo("OEM_ORDER", "新委托单待接单", "warn", "委托单", m.getMoNo(), "计划日期 " + m.getPlannedDate() + "，请接单并回复交期"));
            } else if (state == ReplyState.ANSWERED) {
                out.add(todo("OEM_ORDER", "异议已答复，待接单", "warn", "委托单", m.getMoNo(), "请在门户查看品牌方的答复，再接单或提出异议"));
            }
            // 已经交了申报、等品牌方入库的不再催交期
            if (report != null && report.getStatus() == OemReportStatus.SUBMITTED) {
                continue;
            }
            switch (DeliveryRule.promise(m.getPlannedDate(), m.getPromisedDate(), today)) {
                case MISSING -> {
                    if (state == ReplyState.CONFIRMED) {
                        out.add(todo("OEM_PROMISE", "待回复交期", "warn", "委托单", m.getMoNo(), "计划日期 " + m.getPlannedDate() + "，请回复承诺交期"));
                    }
                }
                case PASSED -> out.add(todo("OEM_PROMISE", "交期已过", "bad", "委托单", m.getMoNo(), "承诺交期 " + m.getPromisedDate() + "，请更新交期并写明原因"));
                default -> {
                    if (!m.getPromisedDate().isAfter(today.plusDays(DeliveryRule.DUE_WARN_DAYS))) {
                        out.add(todo("OEM_PROMISE", "交期临近", "warn", "委托单", m.getMoNo(), "承诺交期 " + m.getPromisedDate()));
                    }
                }
            }
        }
    }

    private void standards(Long factoryId, List<MfgOrder> open, List<Todo> out) {
        List<Long> itemIds = SuppliedMaterials.of(open, formulaLines, boms, bomLines).stream().map(SuppliedMaterials.Need::itemId).distinct().toList();
        long waiting = SuppliedMaterials.unconfirmed(factoryId, itemIds, specs, specAcks).values().stream().filter(SupplySpecRule.State::awaitingAck).count();
        if (waiting > 0) {
            out.add(todo("OEM_SPEC", "物料验收标准待确认", "warn", "验收标准", waiting + " 种物料", "请在门户查看并确认"));
        }
        Set<Long> sent = SuppliedBatches.of(open, issues).stream().map(SuppliedBatches.Sent::batchId).collect(Collectors.toCollection(HashSet::new));
        if (!sent.isEmpty()) {
            sent.removeAll(resultAcks.findByFactoryIdInAndBatchIdIn(List.of(factoryId), sent).stream().map(OemResultAck::getBatchId).collect(Collectors.toSet()));
        }
        if (!sent.isEmpty()) {
            out.add(todo("OEM_RESULT", "物料验收结果待确认", "warn", "验收结果", sent.size() + " 批物料", "请在门户查看并确认"));
        }
    }

    private void statements(Long factoryId, List<Todo> out) {
        for (SupplierStatement s : statements.findBySupplierIdAndStatusIn(factoryId, List.of(StatementStatus.SENT, StatementStatus.CONFIRMED))) {
            if (s.invoiceCorrectionPending()) {
                out.add(todo("OEM_STATEMENT", "发票已退回，待更正", "warn", "对账单", s.getStatementNo(), "请在门户查看退回原因并重新登记发票"));
            } else {
                boolean confirm = s.getStatus() == StatementStatus.SENT;
                out.add(todo("OEM_STATEMENT", confirm ? "对账单待确认" : "对账单待开票", "warn", "对账单", s.getStatementNo(),
                        confirm ? "请在门户核对并确认" : "请开票并在门户登记发票"));
            }
        }
    }

    private static Todo todo(String kind, String label, String level, String title, String ref, String detail) {
        return new Todo(kind, label, level, title, ref, detail, ROUTE);
    }
}
