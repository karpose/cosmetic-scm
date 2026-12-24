package com.cosmetic.scm.purchase;

import static com.cosmetic.scm.report.ReportTable.row;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ReceiptCheckItem;
import com.cosmetic.scm.purchase.ReceiptCheckService.CheckView;
import com.cosmetic.scm.purchase.ReceiptCheckService.ItemView;
import com.cosmetic.scm.purchase.ReceiptCheckService.RowView;
import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表（receipt-checks）：物料进货查验记录。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class PurchaseReports {

    private final ReceiptCheckService receiptChecks;
    private final TimeProvider time;

    @Bean
    ReportDefinition receiptChecksExport() {
        return ReportDefinition.of("receipt-checks", this::receiptChecksReport);
    }

    private ReportTable receiptChecksReport(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? time.today() : to;
        LocalDate f = from == null ? t.minusYears(1) : from;
        List<String> header = new ArrayList<>(List.of("收货时间", "采购单", "供应商", "物料编码", "物料", "生产企业", "批号", "供应商批号", "生产日期", "有效期至",
                "实收数量", "单位", "COA 编号", "批次状态", "验收结果", "送货单号"));
        Arrays.stream(ReceiptCheckItem.values()).map(ReceiptCheckItem::getLabel).forEach(header::add);
        header.addAll(List.of("不符情况", "验收人", "登记时间"));
        List<List<Object>> rows = new ArrayList<>();
        for (RowView r : receiptChecks.exportRows(f, t)) {
            CheckView c = r.check();
            List<Object> line = new ArrayList<>(row(r.receivedAt(), r.poNo(), r.supplierName(), r.itemCode(), r.itemName(), r.makerName(), r.batchNo(),
                    r.extBatchNo(), r.mfgDate(), r.expDate(), r.qty(), r.unit(), r.coaNo(), r.batchStatusLabel(), r.statusLabel(), c == null ? null : c.deliveryNo()));
            Map<ReceiptCheckItem, ItemView> items = c == null ? Map.of() : c.items().stream().collect(Collectors.toMap(ItemView::item, Function.identity()));
            for (ReceiptCheckItem i : ReceiptCheckItem.values()) {
                line.add(c == null ? null : items.containsKey(i) ? items.get(i).resultLabel() : "不适用");
            }
            line.add(c == null ? null : c.issueNote());
            line.add(c == null ? null : c.checkedBy());
            line.add(c == null ? null : c.checkedAt());
            rows.add(line);
        }
        return new ReportTable("物料进货查验记录", header, rows);
    }
}
