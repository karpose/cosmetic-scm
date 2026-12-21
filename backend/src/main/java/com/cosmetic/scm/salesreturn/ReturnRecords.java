package com.cosmetic.scm.salesreturn;

import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.sales.SalesRecordService;

/** 退货明细、导出和自查共用同一口径，未存快照的行只在读取时回退。 */
public final class ReturnRecords {
    private ReturnRecords() {
    }

    public static String netContent(SalesReturnLine line, Item item) {
        if (line.getNetContent() != null) return line.getNetContent();
        return item == null ? null : SalesRecordService.netContentOf(item);
    }
}
