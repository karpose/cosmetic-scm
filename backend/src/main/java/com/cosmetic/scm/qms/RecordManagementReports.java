package com.cosmetic.scm.qms;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class RecordManagementReports {
    private final RecordManagementService records;

    @Bean
    ReportDefinition accessReviewsExport() {
        return ReportDefinition.of("access-reviews", Capability.MANAGE_RECORDS, (from, to) ->
                new ReportTable("账号权限复核记录", List.of("编号", "复核日期", "复核人", "复核范围", "在用内部账号数", "账号及角色快照",
                        "是否发现问题", "发现的问题", "处理结果", "登记时间", "作废原因", "作废人", "作废时间"),
                        records.reviews(from, to).stream().map(r -> row(r.getId(), r.getRecordDate(), r.getReviewer(),
                                r.getReviewScope(), r.getAccountCount(), r.getAccountSnapshot(), r.isIssuesFound() ? "是" : "否",
                                r.getFindings(), r.getResolution(), r.getCreatedAt(), r.getVoidReason(), r.getVoidedBy(), r.getVoidedAt())).toList()));
    }

    @Bean
    ReportDefinition backupDrillsExport() {
        return ReportDefinition.of("backup-drills", Capability.MANAGE_RECORDS, (from, to) ->
                new ReportTable("备份恢复演练记录", List.of("编号", "演练日期", "备份文件名或时间点", "恢复环境", "核对内容", "结果",
                        "用时（分钟）", "执行人", "复核人", "登记时间", "作废原因", "作废人", "作废时间"),
                        records.drills(from, to).stream().map(r -> row(r.getId(), r.getRecordDate(), r.getBackupRef(), r.getRestoreEnv(),
                                r.getChecksDone(), r.isSuccessful() ? "成功" : "失败", r.getDurationMinutes(), r.getPerformedBy(),
                                r.getReviewer(), r.getCreatedAt(), r.getVoidReason(), r.getVoidedBy(), r.getVoidedAt())).toList()));
    }
}
