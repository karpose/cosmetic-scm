package com.cosmetic.scm.domain.rules;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 成品的出厂检验项目（《化妆品生产质量管理规范》第五十五条第一款；检查要点委托生产版第 13 项）：
 * 上市前检验合格，检验项目至少包括出厂检验项目。哪些是出厂检验项目由企业在质量标准上标出，这里不判断标得对不对。
 */
public final class FactoryTestRule {

    public enum Status {
        OK("出厂检验项目都已检验"),
        NO_SPEC("没有生效的质量标准"),
        NOT_MARKED("质量标准没有标出出厂检验项目"),
        NOT_TESTED("检验记录里缺出厂检验项目");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    /** missing：没有检验的出厂检验项目，按标准里的顺序。 */
    public record Result(Status status, List<String> missing) {

        public String description() {
            return status.getLabel() + (missing.isEmpty() ? "" : "：" + String.join("、", missing));
        }
    }

    private FactoryTestRule() {
    }

    /** 只看标准：有没有生效的标准、有没有标出出厂检验项目。 */
    public static Status ofSpec(boolean hasSpec, Collection<String> factoryTests) {
        return !hasSpec ? Status.NO_SPEC : factoryTests.isEmpty() ? Status.NOT_MARKED : Status.OK;
    }

    /**
     * 核对一个批次。factoryTests：现行标准标出的出厂检验项目；tested：最近一次有效检验做过的项目，没有检验记录传空。
     * 检验可能是按旧版标准做的，两版的项目编号不同，所以按项目名称比较（去掉首尾空格）。
     */
    public static Result check(boolean hasSpec, Collection<String> factoryTests, Collection<String> tested) {
        Status spec = ofSpec(hasSpec, factoryTests);
        if (spec != Status.OK) {
            return new Result(spec, List.of());
        }
        Set<String> done = tested.stream().map(String::strip).collect(Collectors.toSet());
        List<String> missing = factoryTests.stream().map(String::strip).filter(n -> !done.contains(n)).toList();
        return new Result(missing.isEmpty() ? Status.OK : Status.NOT_TESTED, missing);
    }
}
