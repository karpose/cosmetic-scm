package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 关键原料留样（GMP 第三十条第二款）：数量够不够、保存到哪天。 */
public final class KeyMaterialRule {

    private KeyMaterialRule() {
    }

    /** 一批关键原料的留样情况。 */
    public enum State {
        OK("已留样"),
        MISSING("没有留样");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** 留样要满足原料质量检验的要求：不能少于目录里定的数量。 */
    public static boolean enough(BigDecimal qty, BigDecimal min) {
        return qty != null && qty.compareTo(min) >= 0;
    }

    /** 最早能处理的日子：有效期届满后再保存 keepMonths 个月。没有有效期的返回 null，由登记人填。 */
    public static LocalDate minUntil(LocalDate expDate, int keepMonths) {
        return expDate == null ? null : expDate.plusMonths(keepMonths);
    }

    /** 批次有效期更正以后保存到哪天：按新有效期重算；登记时特意多留的，不提前。 */
    public static LocalDate corrected(LocalDate current, LocalDate oldExp, LocalDate newExp, int keepMonths) {
        LocalDate min = minUntil(newExp, keepMonths);
        if (min == null) {
            return current;
        }
        boolean extended = oldExp == null || current.isAfter(minUntil(oldExp, keepMonths));
        return extended && current.isAfter(min) ? current : min;
    }
}
