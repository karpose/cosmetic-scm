package com.cosmetic.scm.oemcontract;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（合同和名录），由 ReportService 统一做权限、行数上限、审计和生成文件。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OemContractReports {

    private final OemContractService oemContracts;

    @Bean
    ReportDefinition oemContractsExport() {
        return ReportDefinition.of("oem-contracts", (from, to) -> oemContractsReport());
    }

    @Bean
    ReportDefinition oemRosterExport() {
        return ReportDefinition.of("oem-roster", (from, to) -> {
            List<List<Object>> rows = new ArrayList<>();
            oemContracts.roster().forEach(r -> rows.add(row(r.fgCode(), r.fgName(), r.filingNo(), r.factoryName(), r.address(),
                    r.licenseNo(), r.licenseExpiry(), r.contact(), r.contractText(), r.firstOrderDate(),
                    r.lastOrderDate(), r.orderCount(), r.disabled() ? "是" : "否", r.archive().qualification() ? "有" : "缺",
                    r.archive().signedScan() ? "有" : "缺", r.archive().assessment() ? "有" : "缺", r.archive().complete() ? "完整" : "不完整")));
            return new ReportTable("受托生产企业名录", List.of("成品编码", "成品名称", "注册证或备案编号", "受托厂", "地址", "生产许可证编号",
                    "许可证有效期至", "联系方式", "合同编号和合同期", "首次委托单日期", "最近委托单日期", "委托单数", "已停用",
                    "资质文件", "已签批合同扫描件", "供应商审核记录", "管理档案"), rows);
        });
    }

    private ReportTable oemContractsReport() {
        List<List<Object>> rows = new ArrayList<>();
        var clauses = OemContractService.CLAUSES;
        oemContracts.listAll().forEach(c -> rows.add(row(c.contractNo(), c.extNo(), c.factoryName(), c.title(), c.signedOn(), c.validFrom(), c.validTo(),
                c.stateLabel(), c.products().stream().map(p -> p.code() + " " + p.label()).collect(java.util.stream.Collectors.joining("、")),
                c.rmSupplyLabel(), c.pkSupplyLabel(), c.checked().stream().map(k -> clauses.getOrDefault(k, k)).collect(java.util.stream.Collectors.joining("、")),
                c.otherTerms(), String.join("；", c.mismatches()), c.createdBy(), c.approvedBy(), c.approvedAt(), c.terminatedAt(), c.endReason(),
                c.recordKeeperLabel(), c.missingClauses().stream().map(OemContractService.Option::label).collect(java.util.stream.Collectors.joining("、")),
                c.supplementNote(), c.supplementBy(), c.supplementAt())));
        return new ReportTable("委托生产合同", List.of("系统编号", "合同编号", "受托生产企业", "合同名称", "签订日期", "开始日期", "结束日期", "状态", "覆盖的成品",
                "原料", "包材", "签批时确认的约定事项", "其他约定", "和 BOM 不一致", "登记人", "签批人", "签批时间", "终止时间", "终止或作废原因",
                "物料进货查验记录", "还没确认的约定事项", "补充确认依据", "补充确认人", "补充确认时间"), rows);
    }
}
