package com.cosmetic.scm.plm;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.List;
import java.util.stream.Collectors;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（consistency-reviews）：生产一致性审核记录。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class ConsistencyReports {

    private final ConsistencyReviewService service;

    @Bean
    ReportDefinition consistencyReviewsExport() {
        return ReportDefinition.of("consistency-reviews", (from, to) -> new ReportTable("生产一致性审核记录",
                List.of("审核单号", "时机", "成品编码", "产品名称", "注册证 / 备案编号", "配方版本", "标签设计稿", "生产方", "生产方地址", "生产许可证", "工艺依据", "送审说明",
                        "结论", "审核内容", "审核意见", "风险控制措施", "偏差编号", "送审人", "送审时间", "审核人", "审核时间", "撤回原因", "撤回人", "撤回时间"),
                service.listAll().stream().map(r -> row(r.reviewNo(), r.kindLabel(), r.fgCode(), r.fgName(), r.filingNo(), "V" + r.formulaVersionNo(), r.artworks(),
                        r.factoryName(), r.factoryAddress(), r.factoryLicense(), r.processBasis(), r.note(), r.statusLabel(),
                        r.items().stream().map(i -> i.itemLabel() + (i.conform() ? "一致" : "不一致") + (i.note() == null ? "" : "（" + i.note() + "）")).collect(Collectors.joining("；")),
                        r.conclusion(), r.measures(), r.deviationNo(), r.createdBy(), r.createdAt(), r.reviewedBy(), r.reviewedAt(),
                        r.withdrawReason(), r.withdrawnBy(), r.withdrawnAt())).toList()));
    }
}
