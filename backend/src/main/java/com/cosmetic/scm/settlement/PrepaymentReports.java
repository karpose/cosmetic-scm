package com.cosmetic.scm.settlement;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 预付款台账，按申请日期筛选。带金额，按采购价格权限导。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class PrepaymentReports {

    private final PrepaymentService prepayments;

    @Bean
    ReportDefinition prepaymentsExport() {
        return ReportDefinition.of("prepayments", Capability.VIEW_PURCHASE_PRICE, (from, to) -> new ReportTable("预付款",
                List.of("申请时间", "预付款单号", "供应商 / 受托厂", "采购单 / 委托单", "单据状态", "单据合计", "预付金额", "付款约定", "约定付款日期", "状态", "付款日期", "已抵扣", "已退回", "余额", "抵扣的对账单",
                        "申请人", "审批人", "审批时间", "作废人", "作废原因"),
                prepayments.listAll().stream().filter(p -> within(p.createdAt().toLocalDate(), from, to)).map(p -> Arrays.<Object>asList(p.createdAt(), p.prepayNo(), p.partnerName(), p.orderNo(),
                        p.orderStatusLabel(), p.orderAmount(), p.amount(), p.terms(), p.dueOn(), p.statusLabel(), p.paidOn(), p.usedAmount(), p.refundedAmount(), p.balance(),
                        p.records().stream().filter(r -> r.statementNo() != null).map(r -> r.statementNo() + " " + r.typeLabel() + " " + r.amount().toPlainString()).collect(Collectors.joining("；")),
                        p.createdBy(), p.approvedBy(), p.approvedAt(), p.cancelledBy(), p.cancelReason())).toList()));
    }

    private static boolean within(LocalDate day, LocalDate from, LocalDate to) {
        return (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to));
    }
}
