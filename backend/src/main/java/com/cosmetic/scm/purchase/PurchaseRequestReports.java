package com.cosmetic.scm.purchase;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.purchase.PurchaseRequestService.OrderView;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 采购申请台账，一行物料一行，按申请日期筛选。数量能推出配方用量，和页面一样不给销售和只读账号。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class PurchaseRequestReports {

    private final PurchaseRequestService requests;

    @Bean
    ReportDefinition purchaseRequestsExport() {
        return ReportDefinition.of("purchase-requests", Capability.VIEW_FORMULA, (from, to) -> new ReportTable("采购申请",
                List.of("申请单号", "申请时间", "申请人", "需要日期", "用途", "生产单", "状态", "物料编码", "物料名称", "单位", "申请数量", "已下单", "已到货", "未下单", "采购单", "说明",
                        "批准或退回人", "处理时间", "处理说明", "关闭或撤回人", "关闭或撤回原因", "到齐时间"),
                requests.listAll().stream().filter(r -> within(r.requestedAt().toLocalDate(), from, to)).flatMap(r -> r.lines().stream().map(l -> Arrays.<Object>asList(
                        r.requestNo(), r.requestedAt(), r.requestedBy(), r.neededBy(), r.reason(), r.moNo(), r.statusLabel(), l.itemCode(), l.itemName(), l.unit(), l.qty(),
                        l.ordered(), l.received(), l.remaining(), l.orders().stream().map(OrderView::poNo).distinct().collect(Collectors.joining("、")), l.note(),
                        r.decidedBy(), r.decidedAt(), r.decisionNote(), r.closedBy(), r.closeReason(), r.doneAt()))).toList()));
    }

    private static boolean within(LocalDate day, LocalDate from, LocalDate to) {
        return (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to));
    }
}
