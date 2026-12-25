package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.domain.CheckResult;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.ReceiptCheckItem;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule.Status;

import org.junit.jupiter.api.Test;

/** 来料验收的填写要求、超收上限。 */
class ReceiptRulesTest {

    private static Map<ReceiptCheckItem, CheckResult> all(CheckResult r) {
        Map<ReceiptCheckItem, CheckResult> m = new EnumMap<>(ReceiptCheckItem.class);
        for (ReceiptCheckItem i : ReceiptCheckItem.values()) {
            m.put(i, r);
        }
        return m;
    }

    @Test
    void onlyRawMaterialsHaveTheImportItem() {
        assertThat(ReceiptCheckRule.items(ItemType.RM)).contains(ReceiptCheckItem.IMPORT);
        assertThat(ReceiptCheckRule.items(ItemType.PK)).doesNotContain(ReceiptCheckItem.IMPORT).hasSize(4);
        var m = all(CheckResult.OK);
        m.remove(ReceiptCheckItem.IMPORT);
        assertThat(ReceiptCheckRule.problem(ItemType.PK, m, null)).isEmpty();
        assertThat(ReceiptCheckRule.problem(ItemType.RM, m, null)).get().asString().contains("还没选“进口检验检疫证明”");
    }

    @Test
    void onlyTheImportItemCanBeNotApplicable() {
        var m = all(CheckResult.OK);
        m.put(ReceiptCheckItem.IMPORT, CheckResult.NA);
        assertThat(ReceiptCheckRule.problem(ItemType.RM, m, null)).isEmpty();
        assertThat(ReceiptCheckRule.status(m.values())).isEqualTo(Status.OK);
        m.put(ReceiptCheckItem.CERT, CheckResult.NA);
        assertThat(ReceiptCheckRule.problem(ItemType.RM, m, null)).get().asString().contains("不能选不适用");
    }

    @Test
    void anIssueNeedsANote() {
        var m = all(CheckResult.OK);
        m.put(ReceiptCheckItem.LABEL, CheckResult.ISSUE);
        assertThat(ReceiptCheckRule.status(m.values())).isEqualTo(Status.ISSUE);
        assertThat(ReceiptCheckRule.problem(ItemType.RM, m, " ")).get().asString().contains("写明具体情况");
        assertThat(ReceiptCheckRule.problem(ItemType.RM, m, "标签批号和报告不同")).isEmpty();
        assertThat(ReceiptCheckRule.status(List.of())).isEqualTo(Status.MISSING);
    }

    @Test
    void overReceiptIsCumulativeAndRoundsDown() {
        assertThat(OverReceiptRule.limit(new BigDecimal("1000"), new BigDecimal("3"))).isEqualByComparingTo("1030");
        assertThat(OverReceiptRule.limit(new BigDecimal("1000"), BigDecimal.ZERO)).isEqualByComparingTo("1000");
        assertThat(OverReceiptRule.limit(new BigDecimal("0.0333"), new BigDecimal("1"))).isEqualByComparingTo("0.0336");
        assertThat(OverReceiptRule.receivable(new BigDecimal("1000"), new BigDecimal("990"), new BigDecimal("3"))).isEqualByComparingTo("40");
        // 比例调低以后，已经多收的不会算成负数
        assertThat(OverReceiptRule.receivable(new BigDecimal("1000"), new BigDecimal("1030"), BigDecimal.ZERO)).isEqualByComparingTo("0");
    }
}
