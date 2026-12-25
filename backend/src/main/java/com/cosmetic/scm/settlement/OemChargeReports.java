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

/** 受托厂扣款台账，按登记日期筛选。带金额，按采购价格权限导。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OemChargeReports {

    private final OemChargeService charges;

    @Bean
    ReportDefinition oemChargesExport() {
        return ReportDefinition.of("oem-charges", Capability.VIEW_PURCHASE_PRICE, (from, to) -> new ReportTable("受托厂扣款",
                List.of("登记时间", "扣款编号", "受托生产企业", "委托单", "成品", "批次", "受托厂批号", "种类", "含税金额", "税率%", "原因", "状态", "异议", "确认人", "确认时间", "书面确认日期", "书面凭证",
                        "对账单", "登记人", "作废人", "作废原因"),
                charges.listAll().stream().filter(c -> within(c.createdAt().toLocalDate(), from, to)).map(c -> Arrays.<Object>asList(c.createdAt(), c.chargeNo(), c.factoryName(), c.moNo(),
                        c.fgName(), c.batchNo(), c.extBatchNo(), c.kindLabel(), c.amount(), c.taxRate(), c.reason(), c.statusLabel(), c.disputeNote(), c.confirmedBy(), c.confirmedAt(),
                        c.confirmedOn(), c.confirmReference(), c.statementNo(), c.createdBy(), c.cancelledBy(), c.cancelReason())).toList()));
    }

    private static boolean within(LocalDate day, LocalDate from, LocalDate to) {
        return (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to));
    }
}
