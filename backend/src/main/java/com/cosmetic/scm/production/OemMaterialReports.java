package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 委托生产的导出报表：受托厂物料的签收、对账、余料处理（数量能推出用量，按配方权限导），生产单变更和返工。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OemMaterialReports {

    private final OemReceiptService receipts;
    private final OemCountService counts;
    private final OemDisposalService disposals;
    private final OrderChangeService changes;
    private final ReworkService reworks;
    private final FactoryPerformance performance;
    private final OemExecutionService oemExecution;
    private final TimeProvider time;

    @Bean
    ReportDefinition oemMaterialReceiptsExport() {
        return ReportDefinition.of("oem-material-receipts", Capability.VIEW_FORMULA, (from, to) -> table("品牌供料签收",
                List.of("到货日期", "受托生产企业", "委托单", "批号", "物料编码", "物料", "单位", "发出数量", "实收数量", "差异说明", "方式", "签收人", "处理方式", "处理说明", "处理人", "处理时间"),
                from, to, (p, rows) -> receipts.between(p.from(), p.to()).forEach(r -> rows.add(Arrays.asList(r.receivedOn(), r.factoryName(), r.moNo(), r.batchNo(),
                        r.itemCode(), r.itemName(), r.unit(), r.sentQty(), r.receivedQty(), r.problemNote(), r.methodLabel(), r.receiver(),
                        r.open() ? "待处理" : r.resolutionLabel(), r.resolveNote(), r.resolvedBy(), r.resolvedAt())))));
    }

    @Bean
    ReportDefinition oemMaterialCountsExport() {
        return ReportDefinition.of("oem-material-counts", Capability.VIEW_FORMULA, (from, to) -> table("寄存物料对账",
                List.of("盘点日期", "对账编号", "受托生产企业", "寄存仓", "批号", "物料编码", "物料", "单位", "账面", "实盘", "差异", "说明", "处理方式", "处理说明", "状态", "账上没有的料", "差异原因",
                        "盘点单", "方式", "盘点人", "处理人"),
                from, to, (p, rows) -> counts.between(p.from(), p.to()).forEach(c -> {
                    if (c.lines().isEmpty()) {
                        rows.add(Arrays.asList(c.countedOn(), c.countNo(), c.factoryName(), c.warehouseName(), null, null, null, null, null, null, null, null, null, null,
                                c.statusLabel(), c.extraNote(), c.resolveNote(), c.invDocNo(), c.methodLabel(), c.counter(), c.resolvedBy()));
                    }
                    c.lines().forEach(l -> rows.add(Arrays.asList(c.countedOn(), c.countNo(), c.factoryName(), c.warehouseName(), l.batchNo(), l.itemCode(), l.itemName(),
                            l.unit(), l.bookQty(), l.countedQty(), l.diff(), l.note(), l.resolutionLabel(), l.resolveNote(), c.statusLabel(), c.extraNote(), c.resolveNote(),
                            c.invDocNo(), c.methodLabel(), c.counter(), c.resolvedBy())));
                })));
    }

    @Bean
    ReportDefinition oemMaterialDisposalsExport() {
        return ReportDefinition.of("oem-material-disposals", Capability.VIEW_FORMULA, (from, to) -> table("受托厂余料处理",
                List.of("处理日期", "处理编号", "处理方式", "受托生产企业", "寄存仓", "退回仓库", "批号", "物料编码", "物料", "单位", "数量", "原因", "销毁方式", "见证人", "签批人", "证明文件", "库存单据", "登记人"),
                from, to, (p, rows) -> disposals.between(p.from(), p.to()).forEach(d -> d.lines().forEach(l -> rows.add(Arrays.asList(d.handledOn(), d.disposalNo(),
                        d.kindLabel(), d.factoryName(), d.warehouseName(), d.toWarehouseName(), l.batchNo(), l.itemCode(), l.itemName(), l.unit(), l.qty(), d.reason(),
                        d.methodNote(), d.witness(), d.signedByName(), d.toWarehouseName() != null ? "不需要" : d.proofMissing() ? "没有上传" : "已上传", d.invDocNo(), d.createdBy()))))));
    }

    @Bean
    ReportDefinition orderChangesExport() {
        return ReportDefinition.of("mo-changes", (from, to) -> table("生产单变更",
                List.of("申请时间", "生产单", "受托生产企业", "成品", "原数量", "新数量", "原计划日期", "新计划日期", "变更原因", "申请人", "状态", "版本", "审批人", "审批时间", "审批说明"),
                from, to, (p, rows) -> changes.between(p.from(), p.to()).forEach(c -> rows.add(Arrays.asList(c.requestedAt(), c.moNo(), c.factoryName(), c.fgName(),
                        c.oldQty(), c.newQty(), c.oldDate(), c.newDate(), c.reason(), c.requestedBy(), c.statusLabel(), c.revisionNo(), c.decidedBy(), c.decidedAt(),
                        c.decisionNote())))));
    }

    @Bean
    ReportDefinition reworkOrdersExport() {
        return ReportDefinition.of("rework-orders", (from, to) -> table("返工记录",
                List.of("下单时间", "返工单", "受托生产企业", "成品", "原批次", "原受托厂批号", "返工数量", "原因分析", "返工评估", "返工方案", "返工控制文件", "下单人", "状态", "批准人", "批准时间", "批准说明",
                        "返工后批次", "返工日期", "入库数量", "返工后结论"),
                from, to, (p, rows) -> reworks.between(p.from(), p.to()).forEach(m -> {
                    var r = m.rework();
                    var outs = m.outputs().isEmpty() ? java.util.Collections.<ProductionService.OutputView>singletonList(null) : m.outputs();
                    outs.forEach(o -> rows.add(Arrays.asList(m.createdAt(), m.moNo(), m.factoryName(), m.fgName(), r.batchNo(), r.extBatchNo(), m.plannedQty(), r.reason(), r.assessment(),
                            r.plan(), r.docNo(), m.createdBy(), m.approvalStatus() == com.cosmetic.scm.domain.PoApproval.PENDING ? "待批准" : m.statusLabel(), m.approvedBy(), m.approvedAt(),
                            m.approvalNote(), o == null ? null : o.batchNo(), o == null ? null : o.reworkDate(), o == null ? null : o.receivedQty(), o == null ? null : o.batchStatusLabel())));
                })));
    }

    @Bean
    ReportDefinition factoryPerformanceExport() {
        return ReportDefinition.of("factory-performance", (from, to) -> new ReportTable("受托厂绩效考核",
                List.of("编码", "受托生产企业", "合格名录", "综合得分", "等级", "已判定成品批次", "不合格批次（含整批报废）", "其中整批报废", "合格率%", "到期委托单", "准时", "超期没完工", "准时率%",
                        "核对用料的委托单", "超耗", "超耗率%", "有承诺交期的", "按第一次承诺交付", "延期次数", "申报被退回", "平均收率%", "最近审核", "审核结论"),
                performance.report(from, to).stream().map(r -> Arrays.<Object>asList(r.code(), r.name(), r.qualified() ? "在名录" : "不在名录", r.score(), r.grade(), r.judged(),
                        r.failed(), r.scrapped(), r.passRatePct(), r.due(), r.onTime(), r.overdueOpen(), r.onTimeRatePct(), r.measured(), r.overused(), r.overuseRatePct(),
                        r.promised(), r.promiseKept(), r.delays(), r.returnedReports(), r.avgYieldPct(), r.lastAuditDate(), r.lastAuditLabel())).toList()));
    }

    @Bean
    ReportDefinition oemFirstArticlesExport() {
        return ReportDefinition.of("oem-first-articles", (from, to) -> new ReportTable("委外首件确认",
                List.of("确认单号", "委托单", "受托生产企业", "成品编码", "成品名称", "抽检数量", "包材版面", "喷码批号", "净含量", "封口密封", "外观感官",
                        "状态", "提交人", "提交时间", "审核人", "审核时间", "审核意见", "说明"),
                oemExecution.listAllFirstArticles().stream().map(fa -> Arrays.<Object>asList(fa.checkNo(), fa.moNo(), fa.factoryName(), fa.fgCode(), fa.fgName(),
                        fa.sampleQty(), fa.packagingOk() ? "合格" : "不合格", fa.codingOk() ? "合格" : "不合格", fa.netContentOk() ? "合格" : "不合格",
                        fa.sealingOk() ? "合格" : "不合格", fa.appearanceOk() ? "合格" : "不合格", fa.statusLabel(), fa.submittedBy(), fa.submittedAt(),
                        fa.reviewedBy(), fa.reviewedAt(), fa.reviewNote(), fa.note())).toList()));
    }

    @Bean
    ReportDefinition oemShipmentsExport() {
        return ReportDefinition.of("oem-shipments", (from, to) -> new ReportTable("委外成品发运",
                List.of("发运单号", "委托单", "受托生产企业", "成品编码", "成品名称", "受托厂批号", "发货数量", "箱数", "托盘数", "承运商", "运单号",
                        "车牌号", "发货日期", "预计到货", "温控条件", "状态", "发货人", "发货时间", "签收人", "签收时间", "签收说明", "备注"),
                oemExecution.listAllShipments().stream().map(s -> Arrays.<Object>asList(s.shipNo(), s.moNo(), s.factoryName(), s.fgCode(), s.fgName(),
                        s.extBatchNo(), s.shipQty(), s.cartonCount(), s.palletCount(), s.carrier(), s.trackingNo(), s.vehicleNo(), s.shipDate(),
                        s.expectedArrival(), s.tempCondition(), s.statusLabel(), s.shippedBy(), s.shippedAt(), s.receivedBy(), s.receivedAt(),
                        s.receiveNote(), s.note())).toList()));
    }

    @Bean
    ReportDefinition oemDisposalRequestsExport() {
        return ReportDefinition.of("oem-disposal-requests", Capability.VIEW_FORMULA, (from, to) -> new ReportTable("受托厂余料处理申请",
                List.of("申请单号", "申请类型", "受托生产企业", "寄存仓", "批号", "物料编码", "物料名称", "单位", "申请数量", "申请原因", "处理方式说明",
                        "状态", "申请人", "申请时间", "审批人", "审批时间", "审批意见"),
                oemExecution.listAllDisposalRequests().stream().map(d -> Arrays.<Object>asList(d.requestNo(), d.kindLabel(), d.factoryName(), d.warehouseName(),
                        d.batchNo(), d.itemCode(), d.itemName(), d.unit(), d.qty(), d.reason(), d.methodNote(), d.statusLabel(), d.requestedBy(),
                        d.requestedAt(), d.reviewedBy(), d.reviewedAt(), d.reviewNote())).toList()));
    }

    @Bean
    ReportDefinition oemPerfSnapshotsExport() {
        return ReportDefinition.of("oem-perf-snapshots", (from, to) -> new ReportTable("受托厂绩效快照",
                List.of("考核周期", "开始日期", "结束日期", "受托生产企业", "合格率%", "准时率%", "超耗率%", "综合得分", "等级", "已通报受托厂",
                        "改进要求", "发布人", "发布时间", "受托厂确认回复", "确认人", "确认时间", "归档人", "归档时间"),
                oemExecution.listAllPerfSnapshots().stream().map(p -> Arrays.<Object>asList(p.periodLabel(), p.periodFrom(), p.periodTo(), p.factoryName(),
                        p.passRatePct(), p.onTimeRatePct(), p.overuseRatePct(), p.score(), p.grade(), p.publishedToOem() ? "是" : "否",
                        p.improvementNote(), p.publishedBy(), p.publishedAt(), p.oemAckNote(), p.oemAckedBy(), p.oemAckedAt(),
                        p.createdBy(), p.createdAt())).toList()));
    }

    private record Period(LocalDate from, LocalDate to) {
    }

    /** 没选日期的按最近一年。 */
    private ReportTable table(String name, List<String> header, LocalDate from, LocalDate to, BiConsumer<Period, List<List<Object>>> fill) {
        LocalDate t = to == null ? time.today() : to;
        List<List<Object>> rows = new ArrayList<>();
        fill.accept(new Period(from == null ? t.minusYears(1) : from, t), rows);
        return new ReportTable(name, header, rows);
    }
}
