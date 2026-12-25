package com.cosmetic.scm.keymaterial;

import static com.cosmetic.scm.report.ReportTable.row;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.keymaterial.KeyMaterialService.EntryView;
import com.cosmetic.scm.keymaterial.RawSampleService.SampleView;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表：关键原料目录（key-materials）、关键原料留样记录（raw-samples）。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class KeyMaterialReports {

    private final KeyMaterialService service;
    private final RawSampleService samples;
    private final TimeProvider time;

    @Bean
    ReportDefinition keyMaterialsExport() {
        return ReportDefinition.of("key-materials", (from, to) -> catalog());
    }

    @Bean
    ReportDefinition rawSamplesExport() {
        return ReportDefinition.of("raw-samples", this::ledger);
    }

    private ReportTable catalog() {
        List<List<Object>> rows = new ArrayList<>();
        for (EntryView e : service.exportRows()) {
            rows.add(row(e.entryNo(), e.itemCode(), e.itemName(), e.spec(), e.reason(), e.storageReq(), e.minQty(), e.unit(), e.qtyBasis(), e.keepMonths(),
                    e.suppliers().stream().map(s -> s.name() + "（" + String.join("、", s.makers()) + "）" + (s.critical() ? "" : "，没标关键原料供应商")).collect(Collectors.joining("；")),
                    e.statusLabel(), e.effectiveFrom(), e.createdBy(), e.createdAt(), e.signedBy(), e.signedAt(), e.rejectNote(), e.retireReason(), e.retiredBy(), e.retiredAt()));
        }
        return new ReportTable("关键原料目录", List.of("编号", "物料编码", "原料", "规格", "认定理由", "贮存条件", "每批至少留样", "单位", "数量依据", "有效期满后保存（月）", "名录内的供应商（生产企业）",
                "状态", "列入时间", "登记人", "登记时间", "签批人", "签批时间", "退回原因", "移出原因", "移出人", "移出时间"), rows);
    }

    private ReportTable ledger(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusYears(1) : from;
        List<List<Object>> rows = new ArrayList<>();
        for (SampleView s : samples.exportRows(f, t)) {
            rows.add(row(s.sampleNo(), s.createdAt(), s.itemCode(), s.itemName(), s.batchNo(), s.extBatchNo(), s.supplierName(), s.makerName(), s.spec(), s.storageReq(),
                    s.mfgDate(), s.expDate(), s.qty(), s.remainingQty(), s.unit(), s.warehouseName(), s.location(), s.retainUntil(), s.statusLabel(), s.createdBy(),
                    s.txns().stream().map(x -> x.typeLabel() + " " + x.qty().stripTrailingZeros().toPlainString() + "：" + x.reason() + "（" + x.doneBy() + " " + x.doneAt().toLocalDate() + "）")
                            .collect(Collectors.joining("；")), s.voidReason()));
        }
        return new ReportTable("关键原料留样记录", List.of("留样编号", "留样时间", "物料编码", "原料", "批号", "供应商批号", "供应商", "生产企业", "规格", "贮存条件", "生产日期", "使用期限至",
                "留样数量", "剩余数量", "单位", "扣减仓库", "存放位置", "保存至", "状态", "登记人", "领用和销毁", "作废原因"), rows);
    }
}
