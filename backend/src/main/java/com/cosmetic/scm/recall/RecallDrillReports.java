package com.cosmetic.scm.recall;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（recall-drills），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class RecallDrillReports {

    private final RecallDrillService recallDrills;

    @Bean
    ReportDefinition recallDrillsExport() {
        return ReportDefinition.of("recall-drills", (from, to) -> recallDrillsReport());
    }

    private ReportTable recallDrillsReport() {
        List<List<Object>> rows = new ArrayList<>();
        recallDrills.listAll().forEach(d -> rows.add(row(d.drillNo(), d.itemCode(), d.itemName(), d.batchNo(), d.scenario(), d.startedBy(), d.startedAt(),
                d.targetHours(), d.finishedAt(), d.elapsedHours(), d.recordedCount() + "/" + d.lines().size(), d.locatedPct(),
                d.status() == com.cosmetic.scm.domain.DrillStatus.IN_PROGRESS ? "" : d.met() ? "达标" : "没达标", String.join("；", d.gaps()),
                d.lines().stream().map(l -> l.seq() + ". " + l.targetLabel() + " " + l.name() + (l.expectedQty() == null ? "" : "（" + l.expectedQty().stripTrailingZeros().toPlainString() + "）")
                        + "：" + (l.resultLabel() == null ? "未登记" : l.resultLabel() + (l.confirmedQty() == null ? "" : " " + l.confirmedQty().stripTrailingZeros().toPlainString())
                        + (l.note() == null ? "" : "，" + l.note()))).collect(java.util.stream.Collectors.joining("；")),
                d.balance(), d.capaNo() == null ? "" : d.capaNo() + "（" + d.capaStatusLabel() + "）", d.summary(), d.statusLabel(), d.submittedBy(), d.submittedAt(),
                d.reviewedBy(), d.reviewedAt(), d.reviewNote(), d.cancelReason())));
        return new ReportTable("召回演练", List.of("编号", "成品编码", "成品", "批号", "模拟情景", "发起人", "发起时间", "目标用时（小时）", "最后联系完", "用时（小时）",
                "已登记 / 对象", "在外数量定位率（%）", "结论", "没达标的原因", "联系结果", "数量平衡", "CAPA", "演练总结", "状态", "提交人", "提交时间",
                "审核人", "审核时间", "审核意见", "作废原因"), rows);
    }
}
