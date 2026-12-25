package com.cosmetic.scm.domain.rules;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.cosmetic.scm.domain.CheckResult;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.ReceiptCheckItem;

/** 来料验收：哪些项目要填，填得对不对，算不算有不符。 */
public final class ReceiptCheckRule {

    public enum Status {
        OK("符合"),
        ISSUE("有不符"),
        MISSING("没有验收记录");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    private ReceiptCheckRule() {
    }

    /** 包材没有进口检验检疫这一项。 */
    public static List<ReceiptCheckItem> items(ItemType type) {
        return Arrays.stream(ReceiptCheckItem.values()).filter(i -> i != ReceiptCheckItem.IMPORT || type == ItemType.RM).toList();
    }

    /** 填写的问题，没有问题的为空。 */
    public static Optional<String> problem(ItemType type, Map<ReceiptCheckItem, CheckResult> results, String issueNote) {
        for (ReceiptCheckItem i : items(type)) {
            CheckResult r = results.get(i);
            if (r == null) {
                return Optional.of("来料验收还没选“" + i.getLabel() + "”");
            }
            if (r == CheckResult.NA && i != ReceiptCheckItem.IMPORT) {
                return Optional.of("“" + i.getLabel() + "”不能选不适用");
            }
        }
        if (status(results.values()) == Status.ISSUE && (issueNote == null || issueNote.isBlank())) {
            return Optional.of("来料验收有不符的，请写明具体情况");
        }
        return Optional.empty();
    }

    public static Status status(Collection<CheckResult> results) {
        return results.isEmpty() ? Status.MISSING : results.contains(CheckResult.ISSUE) ? Status.ISSUE : Status.OK;
    }
}
