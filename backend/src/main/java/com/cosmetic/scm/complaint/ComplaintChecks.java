package com.cosmetic.scm.complaint;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.domain.Severity;
import com.cosmetic.scm.domain.VigilanceDuty;
import com.cosmetic.scm.domain.rules.AdverseReportRule;

/** 投诉和不良反应的判断：页面、关闭前核对、总览待办、GMP 自查第 22、23 项共用。静态方法，不注入服务。 */
public final class ComplaintChecks {

    /** 要形成自查报告的不良反应。 */
    public static final Set<Severity> GRAVE = Set.of(Severity.SERIOUS, Severity.SOCIAL);

    /** 投诉现在走到哪一步。 */
    public enum Stage {
        ASSIGN("待指定处理人"), INVESTIGATE("待调查"), EVALUATE("待质量部评价"), CLOSE("待关闭"), CLOSED("已关闭");

        private final String label;

        Stage(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    private ComplaintChecks() {
    }

    /** 处理这件投诉要由哪一类指定人员来做。 */
    public static VigilanceDuty dutyOf(ComplaintCategory category) {
        return category == ComplaintCategory.ADVERSE ? VigilanceDuty.ADVERSE : VigilanceDuty.COMPLAINT;
    }

    /** 和质量相关的投诉要由质量部门分析评估（检查要点第 22 项第 3 点）；物流和其他类只要求调查。 */
    public static boolean needsEvaluation(ComplaintCategory category) {
        return category != ComplaintCategory.LOGISTICS && category != ComplaintCategory.OTHER;
    }

    /** 严重和可能引发较大社会影响的不良反应要自查并报送自查报告。 */
    public static boolean needsCauseCheck(Complaint c) {
        return c.getCategory() == ComplaintCategory.ADVERSE && GRAVE.contains(c.getSeverity());
    }

    /** 自查报告报送截止日，不要求的返回 null。 */
    public static LocalDate analysisDeadline(Complaint c) {
        return c.getCategory() == ComplaintCategory.ADVERSE ? AdverseReportRule.analysisDeadline(c.getReceivedDate(), c.getSeverity()) : null;
    }

    /** 监测记录缺的必填内容（《化妆品不良反应监测管理办法》第二十四条第二款），不是不良反应的返回空。 */
    public static List<String> missingRecord(Complaint c) {
        List<String> out = new ArrayList<>();
        if (c.getCategory() == ComplaintCategory.ADVERSE) {
            add(out, c.getConsumer(), "报告者信息");
            add(out, c.getAffectedPerson(), "发生不良反应者信息");
            add(out, c.getSymptoms(), "症状或者体征");
            if (c.getOccurredOn() == null) {
                out.add("不良反应发生日期");
            }
        }
        return out;
    }

    public static Stage stage(Complaint c, Collection<VigilanceStaff> onDuty) {
        if (c.getStatus() == CaseStatus.CLOSED) {
            return Stage.CLOSED;
        }
        if (c.getInvestigatedAt() == null) {
            return handlerOnDuty(c, onDuty) ? Stage.INVESTIGATE : Stage.ASSIGN;
        }
        return needsEvaluation(c.getCategory()) && c.getEvaluatedAt() == null ? Stage.EVALUATE : Stage.CLOSE;
    }

    static boolean handlerOnDuty(Complaint c, Collection<VigilanceStaff> onDuty) {
        VigilanceDuty duty = dutyOf(c.getCategory());
        return c.getHandler() != null && onDuty.stream().anyMatch(s -> s.getDuty() == duty && s.getUsername().equals(c.getHandler()));
    }

    /** 那天在任的指定人员。 */
    public static List<VigilanceStaff> onDuty(Collection<VigilanceStaff> all, VigilanceDuty duty, LocalDate day) {
        return all.stream().filter(s -> s.getDuty() == duty && !s.getStartedOn().isAfter(day) && (s.getEndedOn() == null || !s.getEndedOn().isBefore(day))).toList();
    }

    private static void add(List<String> out, String value, String label) {
        if (value == null || value.isBlank()) {
            out.add(label);
        }
    }
}
