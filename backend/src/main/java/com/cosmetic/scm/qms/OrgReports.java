package com.cosmetic.scm.qms;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 本模块的导出报表（org-structure）：法定代表人和被委托人的设置变更、部门和书面职责，
 * 对应主体责任规定第二十四条“设置变更、岗位职责……予以记录并存档备查”。权限、行数上限、审计和生成文件由 ReportService 统一做。
 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class OrgReports {

    private final OrgService org;

    @Bean
    ReportDefinition orgStructureExport() {
        return ReportDefinition.of("org-structure", (from, to) -> orgReport());
    }

    private ReportTable orgReport() {
        OrgService.Overview o = org.overview();
        List<List<Object>> rows = new ArrayList<>();
        for (OrgService.RepView r : o.reps()) {
            rows.add(row(r.titleLabel(), r.repNo(), r.personName(), r.username(), null, null, null, r.appointedOn(), r.endedOn(), r.statusLabel(),
                    r.endReason(), r.hasFile() ? "有" : "缺", r.createdBy(), r.createdAt()));
        }
        for (OrgService.ProxyView p : o.proxies()) {
            rows.add(row("被委托人（委托人 " + p.repName() + "）", p.proxyNo(), p.personName(), p.username(), p.jobTitle(), p.duties(), "权限：" + p.powers()
                    + "；" + p.signedOn() + " 签订授权委托书", p.validFrom(), p.validTo(), p.stateLabel(), p.revokeReason(), p.hasFile() ? "有" : "缺",
                    p.createdBy(), p.createdAt()));
        }
        for (OrgService.DeptView d : o.departments()) {
            rows.add(row("部门", null, d.name(), d.head().name() + "（" + d.head().username() + "）", d.functionLabels(), d.duties(),
                    d.staff().isEmpty() ? null : "管理人员：" + d.staff().stream().map(OrgService.Person::name).collect(Collectors.joining("、")),
                    null, null, d.active() ? "在用" : "停用", null, null, d.updatedBy() == null ? d.createdBy() : d.updatedBy(),
                    d.updatedAt() == null ? d.createdAt() : d.updatedAt()));
        }
        return new ReportTable("组织机构和质量安全职责", List.of("类别", "编号", "姓名或部门", "账号或负责人", "职务或负责的环节", "职责", "权限或管理人员",
                "起始日期", "结束日期", "状态", "卸任或撤销原因", "证明文件", "登记或修改人", "登记或修改时间"), rows);
    }
}
