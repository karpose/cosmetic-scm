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

    /** 申请变更必须写明事项，配方变更的测试都用这一条。 */
    static List<Map<String, Object>> formulaChange() {
        return List.of(Map.of("item", "FORMULA", "detail", "调整原料用量"));
    }

    static List<com.cosmetic.scm.plm.FilingContents.ChangeReq> formulaChangeReq() {
        return List.of(new com.cosmetic.scm.plm.FilingContents.ChangeReq(com.cosmetic.scm.domain.FilingChangeItem.FORMULA, "调整原料用量"));
    }

    /** 指定的项目要整改，其余符合。 */
    static Map<String, Object> review(FilingReviewSubject subject, String password, List<FilingReviewItem> fix) {
        List<Map<String, Object>> items = Arrays.stream(FilingReviewItem.values()).filter(i -> i.getSubject() == subject)
                .map(i -> fix.contains(i) ? Map.<String, Object>of("item", i.name(), "result", "FIX", "note", i.getLabel() + "要改")
                        : Map.<String, Object>of("item", i.name(), "result", "PASS")).toList();
        return Map.of("items", items, "conclusion", "审核意见", "password", password);
    }
}
