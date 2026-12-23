package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 生产一致性审核的有效性（《企业落实化妆品质量安全主体责任监督管理规定》第十七条）：首次生产前审核，之后定期回顾。
 * 审核的是当时的配方、注册备案和标签，这几样变了，原来的结论就不能再用。规定只写“定期”，周期由企业定。
 */
public final class ConsistencyRule {

    private ConsistencyRule() {
    }

    /** 审核依据：生效配方版本、最近一次完成的注册备案、已批准的标签设计稿。 */
    public record Basis(Long formulaVersionId, Long filingId, Set<Long> artworkIds) {
    }

    /** 最近一次有结论的审核。 */
    public record Reviewed(boolean passed, LocalDate on, Basis basis) {
    }

    public enum State {
        OK("一致", false),
        DUE("到期要回顾", false),
        NONE("没有审核", true),
        CHANGED("内容变了，要重新审核", true),
        FAILED("审核不一致", true);

        private final String label;
        private final boolean uncovered;

        State(String label, boolean uncovered) {
            this.label = label;
            this.uncovered = uncovered;
        }

        public String getLabel() {
            return label;
        }

        /** 现在投产没有有效的审核结论。到期未回顾的不算，原来的结论还在。 */
        public boolean isUncovered() {
            return uncovered;
        }
    }

    public static State state(Reviewed last, Basis current, LocalDate day, int intervalMonths) {
        if (last == null) {
            return State.NONE;
        }
        if (!last.passed()) {
            return State.FAILED;
        }
        if (!changes(last.basis(), current).isEmpty()) {
            return State.CHANGED;
        }
        return day.isAfter(due(last.on(), intervalMonths)) ? State.DUE : State.OK;
    }

    /** 下次回顾的截止日，当天不算超期。 */
    public static LocalDate due(LocalDate reviewedOn, int intervalMonths) {
        if (intervalMonths < 1) {
            throw new IllegalArgumentException("回顾周期至少 1 个月");
        }
        return reviewedOn.plusMonths(intervalMonths);
    }

    /** 审核以后变了哪几样。 */
    public static List<String> changes(Basis reviewed, Basis current) {
        List<String> out = new ArrayList<>();
        if (!java.util.Objects.equals(reviewed.formulaVersionId(), current.formulaVersionId())) {
            out.add("生效配方");
        }
        if (!java.util.Objects.equals(reviewed.filingId(), current.filingId())) {
            out.add("注册备案");
        }
        if (!reviewed.artworkIds().equals(current.artworkIds())) {
            out.add("标签设计稿");
        }
        return out;
    }
}
