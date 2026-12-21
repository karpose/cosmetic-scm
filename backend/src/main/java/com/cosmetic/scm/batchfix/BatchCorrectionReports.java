package com.cosmetic.scm.batchfix;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（batch-corrections），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class BatchCorrectionReports {

    private final BatchCorrectionRepository batchCorrections;

    @Bean
    ReportDefinition batchCorrectionsExport() {
        return ReportDefinition.of("batch-corrections", (from, to) -> batchCorrectionsReport());
    }

    private ReportTable batchCorrectionsReport() {
        List<List<Object>> rows = new ArrayList<>();
        for (var r : batchCorrections.listAll()) {
            var c = r.getCorrection();
            rows.add(row(c.getCorrectionNo(), r.getBatchNo(), c.getStatus().getLabel(), c.getOldExtBatchNo(), c.getNewExtBatchNo(),
                    c.getOldMfgDate(), c.getNewMfgDate(), c.getOldExpDate(), c.getNewExpDate(), c.getReason(),
                    c.getRequestedBy(), c.getRequestedAt(), c.getDecidedBy(), c.getDecidedAt(), c.getDecisionNote()));
        }
        return new ReportTable("批次信息更正", List.of("更正单号", "系统批号", "状态", "原外部批号", "拟改外部批号", "原生产日期",
                "拟改生产日期", "原有效期", "拟改有效期", "更正原因", "申请人", "申请时间", "处理人", "处理时间", "处理意见"), rows);
    }
}
