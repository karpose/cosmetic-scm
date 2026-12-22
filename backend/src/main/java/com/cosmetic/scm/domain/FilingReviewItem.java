package com.cosmetic.scm.domain;

import java.util.Arrays;
import java.util.List;

/** 提交前要逐项审核的内容，按主体责任规定第十六条的原文列。 */
public enum FilingReviewItem {
    NAME(FilingReviewSubject.FILING, "产品名称"),
    FORMULA(FilingReviewSubject.FILING, "产品配方"),
    STANDARD(FilingReviewSubject.FILING, "产品执行的标准"),
    LABEL(FilingReviewSubject.FILING, "产品标签"),
    TEST_REPORT(FilingReviewSubject.FILING, "产品检验报告"),
    SAFETY(FilingReviewSubject.FILING, "产品安全评估"),
    EFFICACY(FilingReviewSubject.FILING, "功效宣称评价资料"),
    TRUTH(FilingReviewSubject.ANNUAL, "内容真实"),
    ACCURACY(FilingReviewSubject.ANNUAL, "内容准确");

    private final FilingReviewSubject subject;
    private final String label;

    FilingReviewItem(FilingReviewSubject subject, String label) {
        this.subject = subject;
        this.label = label;
    }

    public FilingReviewSubject getSubject() {
        return subject;
    }

    public String getLabel() {
        return label;
    }

    public static List<FilingReviewItem> of(FilingReviewSubject subject) {
        return Arrays.stream(values()).filter(i -> i.subject == subject).toList();
    }
}
