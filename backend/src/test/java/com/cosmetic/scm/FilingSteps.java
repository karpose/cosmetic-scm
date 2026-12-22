package com.cosmetic.scm;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.domain.FilingReviewItem;
import com.cosmetic.scm.domain.FilingReviewSubject;

/** 备案资料审核接口的请求体，要走完备案的测试共用。 */
final class FilingSteps {

    private FilingSteps() {
    }

    static Map<String, Object> allPass(FilingReviewSubject subject, String password) {
        return review(subject, password, List.of());
    }

    /** 指定的项目要整改，其余符合。 */
    static Map<String, Object> review(FilingReviewSubject subject, String password, List<FilingReviewItem> fix) {
        List<Map<String, Object>> items = Arrays.stream(FilingReviewItem.values()).filter(i -> i.getSubject() == subject)
                .map(i -> fix.contains(i) ? Map.<String, Object>of("item", i.name(), "result", "FIX", "note", i.getLabel() + "要改")
                        : Map.<String, Object>of("item", i.name(), "result", "PASS")).toList();
        return Map.of("items", items, "conclusion", "审核意见", "password", password);
    }
}
