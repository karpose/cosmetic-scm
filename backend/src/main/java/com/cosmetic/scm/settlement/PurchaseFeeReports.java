package com.cosmetic.scm.settlement;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 采购杂费台账，按发生日期筛选。带金额，按采购价格权限导。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class PurchaseFeeReports {

    private final PurchaseFeeService fees;

    @Bean
    ReportDefinition purchaseFeesExport() {
        return ReportDefinition.of("purchase-fees", Capability.VIEW_PURCHASE_PRICE, (from, to) -> new ReportTable("采购杂费",
                List.of("发生日期", "杂费单号", "付给", "种类", "含税金额", "税率%", "费用内容", "关联单据", "单据往来单位", "状态", "对账单", "登记人", "登记时间", "审批人", "审批时间", "作废人", "作废原因"),
                fees.listAll().stream().filter(f -> within(f.incurredOn(), from, to)).map(f -> Arrays.<Object>asList(f.incurredOn(), f.feeNo(), f.partnerName(), f.kindLabel(), f.amount(), f.taxRate(),
                        f.description(), f.orderNo(), f.orderPartnerName(), f.statusLabel(), f.statementNo(), f.createdBy(), f.createdAt(), f.approvedBy(), f.approvedAt(),
                        f.cancelledBy(), f.cancelReason())).toList()));
    }

    private static boolean within(LocalDate day, LocalDate from, LocalDate to) {
        return (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to));
    }
}
