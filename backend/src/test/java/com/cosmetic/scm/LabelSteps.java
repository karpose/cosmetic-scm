package com.cosmetic.scm;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.domain.LabelCheckItem;

/** 标签设计稿评审接口的请求体，要走完设计稿批准的测试共用。 */
final class LabelSteps {

    private LabelSteps() {
    }

    /** 设计稿登记了“不标注生产企业”时的批准：生产企业一项选不标注，其余符合。 */
    static Map<String, Object> approve(String password) {
        return Map.of("items", Arrays.stream(LabelCheckItem.values()).map(i -> line(i, i == LabelCheckItem.MANUFACTURER ? "NA" : "PASS")).toList(), "password", password);
    }

    /** 设计稿登记了生产企业时的批准：各项都符合。 */
    static Map<String, Object> approveListed(String password) {
        return Map.of("items", Arrays.stream(LabelCheckItem.values()).map(i -> line(i, "PASS")).toList(), "password", password);
    }

    /** 指定的项目用给定结果，其余符合（生产企业也是符合）。 */
    static Map<String, Object> approveWith(String password, LabelCheckItem item, String result, String note) {
        return Map.of("items", Arrays.stream(LabelCheckItem.values())
                .map(i -> i != item ? line(i, "PASS") : note == null ? Map.<String, Object>of("item", i.name(), "result", result) : Map.<String, Object>of("item", i.name(), "result", result, "note", note))
                .toList(), "password", password);
    }

    static Map<String, Object> approveOnly(String password, LabelCheckItem... items) {
        return Map.of("items", Arrays.stream(items).map(i -> line(i, "PASS")).toList(), "password", password);
    }

    private static Map<String, Object> line(LabelCheckItem i, String result) {
        return "PASS".equals(result) ? Map.of("item", i.name(), "result", result) : Map.of("item", i.name(), "result", result, "note", "标在彩盒上");
    }
}
