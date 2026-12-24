package com.cosmetic.scm.plm;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表：产品和规格（product-specs）、产品执行的标准（product-standards，含全成分和工艺，按配方权限）。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class ProductReports {

    private final ProductSpecService products;
    private final ProductStandardService standards;

    @Bean
    ReportDefinition productSpecsExport() {
        return ReportDefinition.of("product-specs", null, (from, to) -> specs());
    }

    @Bean
    ReportDefinition productStandardsExport() {
        return ReportDefinition.of("product-standards", Capability.VIEW_FORMULA, (from, to) -> standards());
    }

    private ReportTable specs() {
        List<List<Object>> rows = new ArrayList<>();
        for (var p : products.list()) {
            rows.add(line(p, p.main(), p.specs().isEmpty() ? "只有一个规格" : "主规格"));
            p.specs().forEach(s -> rows.add(line(p, s, "其他规格")));
        }
        return new ReportTable("产品和规格", List.of("产品（主规格编码）", "产品名称", "备案 / 注册编号", "保质期（月）", "规格编码", "规格名称", "归属", "净含量（g）", "标签净含量", "生效配方", "启用"), rows);
    }

    private static List<Object> line(ProductSpecService.ProductRow p, ProductSpecService.SpecRow s, String kind) {
        return row(p.main().code(), p.main().name(), p.filingNo(), p.shelfMonths(), s.code(), s.name(), kind, s.netG(), s.netLabel(),
                s.versionNo() == null ? null : "V" + s.versionNo(), s.active() ? "是" : "否");
    }

    private ReportTable standards() {
        List<List<Object>> rows = new ArrayList<>();
        for (var s : standards.exportRows()) {
            String all = s.ingredients().stream().map(i -> i.name() + "（" + i.purpose() + "）").collect(Collectors.joining("、"));
            for (var l : s.lines()) {
                rows.add(row(s.fgCode(), s.fgName(), s.standardNo(), s.versionNo(), s.current() ? "是" : "否", s.statusLabel(), "V" + s.formulaVersionNo(), all, s.processSummary(),
                        l.sectionLabel(), l.name(), l.limitText(), l.measuresText(), l.remark(), s.usageMethod(), s.warnings(), s.storageCondition(), s.shelfMonths(), s.shelfNote(),
                        s.changeNote(), s.rejectNote(), s.createdBy(), s.createdAt(), s.signedBy(), s.signedAt()));
            }
        }
        return new ReportTable("产品执行的标准", List.of("产品编码", "产品名称", "标准编号", "版本", "现行", "状态", "配方版本", "全成分和使用目的", "生产工艺简述", "指标类别", "项目", "指标",
                "质量管理措施", "简要说明", "使用方法", "安全警示用语", "贮存条件", "使用期限（月）", "使用期限说明", "制定或修改原因", "退回原因", "登记人", "登记时间", "签批人", "签批时间"), rows);
    }
}
