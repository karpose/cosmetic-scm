package com.cosmetic.scm.approvedlist;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.approvedlist.ApprovedMaterialService.EntryView;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（approved-materials）：合格物料供应商名录，检查要点要求的几项内容都在里面。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class ApprovedMaterialReports {

    private final ApprovedMaterialService service;

    @Bean
    ReportDefinition approvedMaterialsExport() {
        return ReportDefinition.of("approved-materials", (from, to) -> table());
    }

    private ReportTable table() {
        List<List<Object>> rows = new ArrayList<>();
        for (EntryView e : service.exportRows()) {
            rows.add(row(e.entryNo(), e.supplierCode(), e.supplierName(), e.supplierAddress(), e.supplierContact(), e.supplierCritical() ? "是" : "否",
                    e.supplierUsable() ? "能" : "不能", e.lastAuditDate(), e.lastAuditResult(), e.itemCode(), e.itemName(), e.itemType().getLabel(),
                    e.qualityReq(), e.makerName(), e.makerAddress(), e.basis(), e.statusLabel(), e.createdBy(), e.createdAt(), e.signedBy(), e.signedAt(),
                    e.rejectNote(), e.retireReason(), e.retiredBy(), e.retiredAt()));
        }
        return new ReportTable("合格物料供应商名录", List.of("名录编号", "供应商编码", "供应商", "供应商地址", "联系方式", "关键供应商", "现在能否下单", "最近审核日期", "最近审核结论",
                "物料编码", "物料", "类型", "质量要求", "生产企业", "生产企业地址", "评价依据", "状态", "登记人", "登记时间", "签批人", "签批时间",
                "退回原因", "移出原因", "移出人", "移出时间"), rows);
    }
}
