package com.cosmetic.scm.domain.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.cosmetic.scm.domain.LabelMakerMark;

/** 标签上标注的生产企业和这批的实际生产企业是否一致（《化妆品标签管理办法》第十条第三项）。 */
public final class LabelMakerRule {

    private LabelMakerRule() {
    }

    /** 一家生产企业：标签上的是登记当时的快照，实际生产方取现在的主数据。 */
    public record Maker(Long partnerId, String name, String address, String licenseNo) {
    }

    /**
     * 用到的一版设计稿。assumed：批次没有记下设计稿版本（工厂代采、期初导入等），拿现行设计稿代替，不能当作实际印刷的版本。
     * mark 为空表示还没登记标签上的生产企业。
     */
    public record Label(String ref, boolean assumed, LabelMakerMark mark, List<Maker> makers) {
    }

    public enum Status {
        OK("标签标注的生产企业与实际生产方一致"),
        MISMATCH("标签标注的生产企业里没有这批的实际生产方"),
        UNCERTAIN("现行设计稿没有标注这批的生产方，实际用的是哪一版要人工核对"),
        NOT_DECLARED("设计稿还没有登记标签上标注的生产企业"),
        CHANGED("生产方的名称、地址或许可证编号与标签登记的不同"),
        NO_ARTWORK("用到的包材没有批准过的标签设计稿"),
        NOT_LABELLED("有设计稿的包材都没有标注生产企业");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** details：有问题的设计稿和原因。 */
    public record Result(Status status, List<String> details) {
    }

    /** 按严重程度取最重的一种：确定印错的在前，其次是说不准的。 */
    public static Result check(Maker actual, List<Label> labels) {
        List<String> mismatch = new ArrayList<>();
        List<String> uncertain = new ArrayList<>();
        List<String> undeclared = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        boolean listed = false;
        for (Label l : labels) {
            if (l.mark() == null) {
                undeclared.add(l.ref());
                continue;
            }
            if (l.mark() == LabelMakerMark.NONE) {
                continue;
            }
            listed = true;
            Maker printed = l.makers().stream().filter(m -> m.partnerId().equals(actual.partnerId())).findFirst().orElse(null);
            if (printed == null) {
                (l.assumed() ? uncertain : mismatch).add(l.ref() + " 标注的是" + String.join("、", l.makers().stream().map(Maker::name).toList()));
                continue;
            }
            List<String> diff = diff(printed, actual);
            if (!diff.isEmpty()) {
                changed.add(l.ref() + "：" + String.join("，", diff));
            }
        }
        if (!mismatch.isEmpty()) {
            return new Result(Status.MISMATCH, mismatch);
        }
        if (!uncertain.isEmpty()) {
            return new Result(Status.UNCERTAIN, uncertain);
        }
        if (!undeclared.isEmpty()) {
            return new Result(Status.NOT_DECLARED, undeclared);
        }
        if (!changed.isEmpty()) {
            return new Result(Status.CHANGED, changed);
        }
        if (labels.isEmpty()) {
            return new Result(Status.NO_ARTWORK, List.of());
        }
        return new Result(listed ? Status.OK : Status.NOT_LABELLED, List.of());
    }

    private static List<String> diff(Maker printed, Maker actual) {
        List<String> out = new ArrayList<>();
        add(out, "名称", printed.name(), actual.name());
        add(out, "地址", printed.address(), actual.address());
        add(out, "许可证编号", printed.licenseNo(), actual.licenseNo());
        return out;
    }

    private static void add(List<String> out, String field, String printed, String actual) {
        if (!Objects.equals(norm(printed), norm(actual))) {
            out.add(field + "标签上是“" + (norm(printed).isEmpty() ? "空" : norm(printed)) + "”，主数据是“" + (norm(actual).isEmpty() ? "空" : norm(actual)) + "”");
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.strip();
    }
}
