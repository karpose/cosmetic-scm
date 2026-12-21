package com.cosmetic.scm.transport;

import static com.cosmetic.scm.report.ReportTable.row;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（transport-records），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class TransportReports {

    private final TransportService transportService;
    private final TimeProvider time;

    @Bean
    ReportDefinition transportRecordsExport() {
        return ReportDefinition.of("transport-records", this::transportRecordsReport);
    }

    private ReportTable transportRecordsReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusMonths(1) : from;
        List<List<Object>> rows = new ArrayList<>();
        transportService.exportRows(f, t).forEach(r -> rows.add(row(r.recordNo(), r.directionLabel(), r.modeLabel(), r.carrier(), r.waybillNo(), r.shippedAt(),
                r.deliveredAt(), r.docs().stream().map(d -> d.docNo()).collect(java.util.stream.Collectors.joining("、")),
                r.docs().stream().map(d -> d.partyName()).filter(java.util.Objects::nonNull).distinct().collect(java.util.stream.Collectors.joining("、")),
                r.docs().stream().map(d -> d.itemsText()).filter(x -> x != null && !x.isBlank()).collect(java.util.stream.Collectors.joining("；")),
                r.docs().stream().map(d -> d.batchesText()).filter(x -> x != null && !x.isBlank()).distinct().collect(java.util.stream.Collectors.joining("、")),
                r.reqText(), r.readingText(), r.device(), r.damaged() ? "是：" + r.damageNote() : "否",
                r.voided() ? "已作废" : r.conforming() ? "符合" : "不符合", r.problem(), r.deviationNo(), r.deviationStatusLabel(), r.note(), r.createdBy(), r.createdAt(),
                r.voidReason(), r.voidedBy(), r.voidedAt())));
        return new ReportTable("运输记录", List.of("记录编号", "方向", "运输方式", "承运单位", "运单号", "发运时间", "到达时间", "单据", "收货方 / 受托厂", "产品和数量", "批次",
                "运输条件（登记时）", "途中温度", "记录仪", "到货异常", "结果", "不符合情况", "偏差编号", "偏差状态", "备注", "登记人", "登记时间", "作废原因", "作废人", "作废时间"), rows);
    }
}
