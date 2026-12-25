package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** 受托厂申报和品牌方完工登记的差异：产量、生产日期、成品批号、代采物料批号和用量、留厂余料。 */
public final class ReportDiff {

    private ReportDiff() {
    }

    public record Facts(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, List<ExtLots.Lot> lots, Map<String, BigDecimal> leftovers,
                        boolean moreBatches, Map<String, BigDecimal> used) {
        public Facts(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, List<ExtLots.Lot> lots, Map<String, BigDecimal> leftovers) {
            this(actualQty, mfgDate, extBatchNo, lots, leftovers, false, Map.of());
        }

        public Facts(BigDecimal actualQty, LocalDate mfgDate, String extBatchNo, List<ExtLots.Lot> lots) {
            this(actualQty, mfgDate, extBatchNo, lots, Map.of());
        }
    }

    /** 每处不一致写一句，先写申报的再写登记的；完全一致时为空。 */
    public static List<String> between(Facts reported, Facts entered, Map<Long, String> itemNames) {
        List<String> out = new ArrayList<>();
        if (reported.actualQty().compareTo(entered.actualQty()) != 0) {
            out.add("实际产量申报 " + plain(reported.actualQty()) + "，登记 " + plain(entered.actualQty()));
        }
        if (!Objects.equals(reported.mfgDate(), entered.mfgDate())) {
            out.add("生产日期申报 " + reported.mfgDate() + "，登记 " + entered.mfgDate());
        }
        if (!text(reported.extBatchNo()).equals(text(entered.extBatchNo()))) {
            out.add("成品批号申报 " + shown(reported.extBatchNo()) + "，登记 " + shown(entered.extBatchNo()));
        }
        Map<Long, Map<String, BigDecimal>> before = byItem(reported.lots());
        Map<Long, Map<String, BigDecimal>> after = byItem(entered.lots());
        Map<Long, String> names = new TreeMap<>();
        before.keySet().forEach(id -> names.put(id, itemNames.getOrDefault(id, "代采物料")));
        after.keySet().forEach(id -> names.put(id, itemNames.getOrDefault(id, "代采物料")));
        names.forEach((id, name) -> {
            Map<String, BigDecimal> a = before.getOrDefault(id, Map.of());
            Map<String, BigDecimal> b = after.getOrDefault(id, Map.of());
            if (!a.equals(b)) {
                out.add(name + " 批号申报 " + lots(a) + "，登记 " + lots(b));
            }
        });
        // 余料按系统批号比
        Map<String, BigDecimal> kept = plainQty(reported.leftovers());
        Map<String, BigDecimal> entry = plainQty(entered.leftovers());
        if (!kept.equals(entry)) {
            out.add("留厂余料申报 " + lots(kept) + "，登记 " + lots(entry));
        }
        if (reported.moreBatches() != entered.moreBatches()) {
            out.add("后续批次申报" + (reported.moreBatches() ? "还有" : "没有了") + "，登记" + (entered.moreBatches() ? "还有" : "没有了"));
        } else if (!plainQty(reported.used()).equals(plainQty(entered.used()))) {
            out.add("本批用料申报 " + lots(plainQty(reported.used())) + "，登记 " + lots(plainQty(entered.used())));
        }
        return out;
    }

    private static Map<String, BigDecimal> plainQty(Map<String, BigDecimal> m) {
        Map<String, BigDecimal> out = new TreeMap<>();
        m.forEach((k, v) -> out.put(k, v.stripTrailingZeros()));
        return out;
    }

    /** 同一批号的用量合计；去掉尾零，10 和 10.0000 算一样。 */
    private static Map<Long, Map<String, BigDecimal>> byItem(List<ExtLots.Lot> lots) {
        Map<Long, Map<String, BigDecimal>> out = new TreeMap<>();
        for (ExtLots.Lot l : lots) {
            out.computeIfAbsent(l.itemId(), k -> new TreeMap<>())
                    .merge(text(l.extBatchNo()), l.qty().stripTrailingZeros(), (x, y) -> x.add(y).stripTrailingZeros());
        }
        return out;
    }

    private static String lots(Map<String, BigDecimal> m) {
        return m.isEmpty() ? "没有填" : String.join("、", m.entrySet().stream().map(e -> e.getKey() + "×" + plain(e.getValue())).toList());
    }

    private static String shown(String s) {
        return text(s).isEmpty() ? "没有填" : text(s);
    }

    private static String text(String s) {
        return s == null ? "" : s.trim();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
