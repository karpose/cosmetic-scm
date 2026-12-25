package com.cosmetic.scm.supplierfile;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（supplier-contracts、supplier-licenses、supplier-changes）。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class SupplierFileReports {

    private final SupplierContractService contracts;
    private final SupplierLicenseService licenses;
    private final SupplierChangeService changes;

    @Bean
    ReportDefinition supplierContractsExport() {
        return ReportDefinition.of("supplier-contracts", (from, to) -> {
            List<List<Object>> rows = new ArrayList<>();
            contracts.listAll().forEach(c -> rows.add(row(c.contractNo(), c.extNo(), c.supplierName(), c.kindLabel(), c.title(), c.signedOn(), c.validFrom(),
                    c.validTo(), c.scopeText(), c.stateLabel(), c.termLabels(), c.createdBy(), c.approvedBy(), c.approvedAt(), c.endedBy(), c.endedAt(), c.endReason())));
            return new ReportTable("采购合同和质量协议", List.of("系统编号", "合同编号", "供应商", "类别", "名称", "签订日期", "开始日期", "结束日期", "覆盖的物料", "状态",
                    "签批时确认写明了", "登记人", "签批人", "签批时间", "终止或作废人", "终止或作废时间", "终止或作废原因"), rows);
        });
    }

    @Bean
    ReportDefinition supplierLicensesExport() {
        return ReportDefinition.of("supplier-licenses", (from, to) -> {
            List<List<Object>> rows = new ArrayList<>();
            licenses.listAll().forEach(l -> rows.add(row(l.supplierName(), l.typeLabel(), l.licenseNo(), l.scopeText(), l.issuedOn(), l.expiresOn(),
                    l.stateLabel(), l.required() ? "是" : "否", l.replacedByNo(), l.createdBy(), l.createdAt(), l.voidedBy(), l.voidReason())));
            return new ReportTable("供应商证照", List.of("供应商", "种类", "编号", "许可范围", "发证日期", "有效期至", "状态", "下单必需", "换成的证照", "登记人", "登记时间",
                    "作废人", "作废原因"), rows);
        });
    }

    @Bean
    ReportDefinition supplierChangesExport() {
        return ReportDefinition.of("supplier-changes", (from, to) -> {
            List<List<Object>> rows = new ArrayList<>();
            changes.exportRows(from, to).forEach(c -> rows.add(row(c.changeNo(), c.supplierName(), c.typeLabels(), c.sourceLabel(), c.foundOn(), c.description(),
                    c.statusLabel() + (c.waitingAudit() ? "（还没审核）" : ""), c.opinion(), c.capaNo(), c.capaStatusLabel(), c.createdBy(), c.createdAt(),
                    c.assessedBy(), c.assessedAt(), c.cancelledBy(), c.cancelReason())));
            return new ReportTable("供应商条件变化", List.of("编号", "供应商", "哪方面", "来源", "发现日期", "变化情况", "评估结论", "评估意见", "CAPA", "CAPA 状态", "登记人",
                    "登记时间", "评估人", "评估时间", "撤回人", "撤回原因"), rows);
        });
    }
}
