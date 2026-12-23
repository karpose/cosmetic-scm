package com.cosmetic.scm.plm;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.plm.RawMaterialService.ComponentView;
import com.cosmetic.scm.plm.RawMaterialService.ProfileView;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（raw-materials）：原料资料，每个组分一行。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class RawMaterialReports {

    private final RawMaterialService service;

    @Bean
    ReportDefinition rawMaterialsExport() {
        return ReportDefinition.of("raw-materials", Capability.VIEW_FORMULA, (from, to) -> table());
    }

    private ReportTable table() {
        List<List<Object>> rows = new ArrayList<>();
        for (ProfileView p : service.exportRows()) {
            if (p.components().isEmpty()) {
                rows.add(line(p, null));
            }
            p.components().forEach(c -> rows.add(line(p, c)));
        }
        return new ReportTable("原料资料", List.of("资料编号", "原料编码", "原料名称", "类型", "生产商", "商品名", "质量规格", "安全信息文件", "使用限制和建议添加量",
                "组分中文名称", "组分 INCI", "CAS 号", "复配百分比（%）", "含量上限（%）", "状态", "登记人", "登记时间", "签批人", "签批时间", "退回原因", "停用原因", "停用人", "停用时间",
                "要维护备案信息的成品", "怎么处理的", "处理人", "处理时间", "备注"), rows);
    }

    private static List<Object> line(ProfileView p, ComponentView c) {
        return row(p.profileNo(), p.itemCode(), p.itemName(), p.kindLabel(), p.makerName(), p.tradeName(), p.grade(), p.fileRef(), p.useLimits(),
                c == null ? null : c.cnName(), c == null ? null : c.inciName(), c == null ? null : c.casNo(), c == null ? null : c.pct(), c == null ? null : c.maxPct(),
                p.statusLabel(), p.createdBy(), p.createdAt(), p.signedBy(), p.signedAt(), p.rejectNote(), p.retireReason(), p.retiredBy(), p.retiredAt(),
                p.filingProducts(), p.filingNote(), p.filingBy(), p.filingAt(), p.note());
    }
}
