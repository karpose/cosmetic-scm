package com.cosmetic.scm.qms;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（retain-observations，按观察日期过滤、不选日期导出全部，含作废的），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class RetainObservationReports {

    private final RetainObservationService observations;

    @Bean
    ReportDefinition retainObservationsExport() {
        return ReportDefinition.of("retain-observations", (from, to) -> {
            List<List<Object>> rows = new ArrayList<>();
            observations.exportRows(from == null ? java.time.LocalDate.of(1900, 1, 1) : from, to == null ? java.time.LocalDate.of(9999, 12, 31) : to).forEach(o -> rows.add(row(o.observedOn(), o.batchNo(), o.itemName(), o.expDate(),
                    o.withinShelfLife() ? "是" : "否", o.checksLabel(), o.resultLabel(), o.note(), o.deviationNo(), o.deviationStatusLabel(),
                    o.createdBy(), o.createdAt(), o.voided() ? "已作废" : "有效", o.voidReason(), o.voidedBy(), o.voidedAt())));
            return new ReportTable("留样观察记录", List.of("观察日期", "批号", "产品", "限期使用日期", "在使用期限内", "观察项目", "结果", "说明", "偏差", "偏差状态",
                    "登记人", "登记时间", "状态", "作废原因", "作废人", "作废时间"), rows);
        });
    }
}
