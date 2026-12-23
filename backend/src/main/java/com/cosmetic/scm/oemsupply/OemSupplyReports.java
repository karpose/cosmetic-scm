package com.cosmetic.scm.oemsupply;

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

/** 本模块的导出报表（oem-supply-specs、oem-spec-acks、oem-result-acks），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OemSupplyReports {

    private final OemSupplyService oemSupply;
    private final OemResultService oemResults;
    private final TimeProvider time;

    @Bean
    ReportDefinition oemSupplySpecsExport() {
        return ReportDefinition.of("oem-supply-specs", (from, to) -> oemSupplySpecsReport());
    }

    @Bean
    ReportDefinition oemSpecAcksExport() {
        return ReportDefinition.of("oem-spec-acks", this::oemSpecAcksReport);
    }

    @Bean
    ReportDefinition oemResultAcksExport() {
        return ReportDefinition.of("oem-result-acks", this::oemResultAcksReport);
    }

    private ReportTable oemResultAcksReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusYears(1) : from;
        List<List<Object>> rows = new ArrayList<>();
        oemResults.ackRecords(f, t).forEach(a -> rows.add(row(a.createdAt(), a.factoryName(), a.itemCode(), a.itemName(), a.batchNo(), a.reportNo(),
                a.methodLabel(), a.receiver(), a.note(), a.createdBy())));
        return new ReportTable("验收结果确认记录", List.of("确认时间", "受托生产企业", "物料编码", "物料", "批号", "检验放行报告", "方式", "受托厂接收人", "备注", "操作账号"), rows);
    }

    private ReportTable oemSupplySpecsReport() {
        List<List<Object>> rows = new ArrayList<>();
        oemSupply.exportRows().forEach(r -> rows.add(row(r.factoryName(), r.itemCode(), r.itemName(), r.itemType(), r.inci(), r.casNo(), r.specNo(), r.specVersion(),
                r.state(), r.lastAck(), r.moNos())));
        return new ReportTable("品牌供料验收标准", List.of("受托生产企业", "物料编码", "物料", "类型", "INCI 名称", "CAS 号", "现行标准", "版本", "受托厂确认", "最近一次确认",
                "在做的委托单"), rows);
    }

    private ReportTable oemSpecAcksReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusYears(1) : from;
        List<List<Object>> rows = new ArrayList<>();
        oemSupply.ackRecords(f, t).forEach(a -> rows.add(row(a.createdAt(), a.factoryName(), a.itemCode(), a.itemName(), a.specNo(), "V" + a.specVersion(),
                a.methodLabel(), a.receiver(), a.note(), a.createdBy())));
        return new ReportTable("验收标准确认记录", List.of("确认时间", "受托生产企业", "物料编码", "物料", "标准编号", "版本", "方式", "受托厂接收人", "备注", "操作账号"), rows);
    }
}
