package com.cosmetic.scm.recall;

import static com.cosmetic.scm.report.ReportTable.row;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 召回记录（recalls）：列齐 GMP 第六十三条要求的产品名称、净含量、使用期限、召回数量、实际召回数量、召回原因、召回时间、
 * 处理结果、向监管部门报告情况，另列停止生产和客户通知。ReportService 统一做权限、行数上限、审计和生成文件。
 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class RecallReports {

    private final RecallService recalls;

    @Bean
    ReportDefinition recallsExport() {
        return ReportDefinition.of("recalls", (from, to) -> recallsReport());
    }

    private ReportTable recallsReport() {
        List<List<Object>> rows = new ArrayList<>();
        recalls.listAll().forEach(r -> {
            BigDecimal outstanding = r.shippedQty().subtract(r.returnedQty());
            String stop = !r.stopProduction() ? "否" : r.stopActive() ? "停产中"
                    : r.stopLiftedAt() != null ? "已解除（" + r.stopLiftedAt().toLocalDate() + " " + r.stopLiftedBy() + "：" + r.stopLiftReason() + "）" : "召回关闭后结束";
            String acks = r.stopOrders().stream().filter(RecallService.StopOrderView::oem)
                    .map(o -> o.moNo() + " " + o.factoryName() + (o.ackedAt() == null ? " 未确认"
                            : o.notifiedAt() != null ? " " + o.notifiedAt().toLocalDate() + " " + o.methodLabel() + "通知 " + o.receiver()
                            : " " + o.ackedAt().toLocalDate() + " 门户确认"))
                    .collect(Collectors.joining("；"));
            String reported = r.reports().stream().map(x -> x.kindLabel() + " " + x.reportDate() + " " + x.authority()
                    + (x.reportRef() == null ? "" : "（" + x.reportRef() + "）")).collect(Collectors.joining("；"));
            rows.add(row(r.recallNo(), r.itemName(), r.netContent(), r.batchNo(), r.expDate(), r.reason(), r.qualityIssue() ? "是" : "否",
                    r.openedAt(), r.openedByName(), outstanding, r.unit(), r.recoveredQty(), r.notifiedCount() + "/" + r.notices().size(),
                    stop, acks, r.disposition(), r.conclusion(), r.statusLabel(), r.closedByName(), r.closedAt(),
                    reported.isEmpty() ? (r.qualityIssue() ? "未登记" : "") : reported));
        });
        return new ReportTable("召回记录", List.of("召回单号", "产品名称", "净含量", "批号", "限期使用日期", "召回原因", "因产品质量问题", "召回时间", "发起人",
                "召回数量（在外）", "单位", "实际召回数量", "已通知客户", "停止生产", "受托厂确认停产", "回收处理结果", "召回总结", "状态", "关闭人", "关闭时间",
                "向监管部门报告情况"), rows);
    }
}
