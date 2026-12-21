package com.cosmetic.scm.oemcontract;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（oem-contracts），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OemContractReports {

    private final OemContractService oemContracts;

    @Bean
    ReportDefinition oemContractsExport() {
        return ReportDefinition.of("oem-contracts", (from, to) -> oemContractsReport());
    }

    private ReportTable oemContractsReport() {
        List<List<Object>> rows = new ArrayList<>();
        var clauses = OemContractService.CLAUSES;
        oemContracts.listAll().forEach(c -> rows.add(row(c.contractNo(), c.extNo(), c.factoryName(), c.title(), c.signedOn(), c.validFrom(), c.validTo(),
                c.stateLabel(), c.products().stream().map(p -> p.code() + " " + p.name()).collect(java.util.stream.Collectors.joining("、")),
                c.rmSupplyLabel(), c.pkSupplyLabel(), c.checked().stream().map(k -> clauses.getOrDefault(k, k)).collect(java.util.stream.Collectors.joining("、")),
                c.otherTerms(), String.join("；", c.mismatches()), c.createdBy(), c.approvedBy(), c.approvedAt(), c.terminatedAt(), c.endReason())));
        return new ReportTable("委托生产合同", List.of("系统编号", "合同编号", "受托生产企业", "合同名称", "签订日期", "开始日期", "结束日期", "状态", "覆盖的成品",
                "原料", "包材", "签批时确认的约定事项", "其他约定", "和 BOM 不一致", "登记人", "签批人", "签批时间", "终止时间", "终止或作废原因"), rows);
    }
}
