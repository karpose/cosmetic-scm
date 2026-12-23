package com.cosmetic.scm.storage;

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

/** 本模块的导出报表（env-records、env-excursions、stock-checks），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class StorageReports {

    private final StorageMonitorService storageMonitor;
    private final TimeProvider time;
    private final StockCheckService stockChecks;

    @Bean
    ReportDefinition envRecordsExport() {
        return ReportDefinition.of("env-records", this::envRecordsReport);
    }

    @Bean
    ReportDefinition envExcursionsExport() {
        return ReportDefinition.of("env-excursions", (from, to) -> envExcursionsReport());
    }

    @Bean
    ReportDefinition stockChecksExport() {
        return ReportDefinition.of("stock-checks", this::stockChecksReport);
    }

    private ReportTable stockChecksReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusYears(1) : from;
        List<List<Object>> rows = new ArrayList<>();
        stockChecks.exportRows(f, t).forEach(c -> c.lines().forEach(l -> rows.add(row(c.checkNo(), c.warehouseName(), c.checkedOn(), l.batchNo(), l.itemCode(), l.itemName(),
                l.qty(), l.unit(), l.expDate(), l.resultLabel(), l.note(), l.deviationNo(), l.deviationStatusLabel(), c.note(), c.createdBy(), c.createdAt(),
                c.voided() ? "已作废" : "有效", c.voidReason(), c.voidedBy(), c.voidedAt()))));
        return new ReportTable("在库成品检查", List.of("检查编号", "仓库", "检查日期", "批号", "产品编码", "产品名称", "在库数量", "单位", "限期使用日期", "结果", "说明和处理安排",
                "偏差编号", "偏差状态", "备注", "登记人", "登记时间", "状态", "作废原因", "作废人", "作废时间"), rows);
    }

    private ReportTable envRecordsReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusMonths(1) : from;
        List<List<Object>> rows = new ArrayList<>();
        storageMonitor.exportRows(f, t).forEach(r -> rows.add(row(r.areaCode(), r.areaName(), r.recordedAt(), r.temp(), r.rh(), r.limitText(),
                r.voided() ? "已作废" : r.inRange() ? "正常" : "超限", r.problem(), r.excursionNo(), r.deviationNo(), r.sourceLabel(), r.device(), r.note(),
                r.createdBy(), r.createdAt(), r.voidReason(), r.voidedBy(), r.voidedAt())));
        return new ReportTable("温湿度记录", List.of("区域编码", "区域名称", "记录时间", "温度（℃）", "相对湿度（%）", "当时的范围", "结果", "超出情况", "超限编号", "偏差编号",
                "来源", "记录仪", "备注", "记录人", "录入时间", "作废原因", "作废人", "作废时间"), rows);
    }

    private ReportTable envExcursionsReport() {
        List<List<Object>> rows = new ArrayList<>();
        storageMonitor.excursionsAll().forEach(e -> rows.add(row(e.excursionNo(), e.areaCode(), e.areaName(), e.kindLabel(), e.startedAt(), e.lastAt(),
                e.readingCount(), e.peakText(), e.limitText(), e.deviationNo(), e.deviationStatusLabel(),
                e.voided() ? "超限记录已作废" : e.stillOut() ? "仍超限" : "已恢复")));
        return new ReportTable("温湿度超限", List.of("超限编号", "区域编码", "区域名称", "区域类型", "第一条超限", "最后一条超限", "超限记录数", "超限读数",
                "区域现在的范围", "偏差编号", "偏差状态", "现在"), rows);
    }
}
