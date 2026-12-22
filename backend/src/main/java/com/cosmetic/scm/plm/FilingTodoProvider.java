package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.AnnualReportRule;

import lombok.RequiredArgsConstructor;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：备案资料待审核、待整改、待提交，年度报告待审核、待提交。注册证到期还在 DashboardService。 */
@Component
@Order(25)
@RequiredArgsConstructor
public class FilingTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("FILING_REVIEW", Set.of(Role.QSO)),
            Map.entry("FILING_FIX", Set.of(Role.MASTER_DATA, Role.QA)),
            Map.entry("FILING_SUBMIT", Set.of(Role.MASTER_DATA, Role.QA)),
            Map.entry("ANNUAL_REPORT_REVIEW", Set.of(Role.QSO)),
            Map.entry("ANNUAL_REPORT_DUE", Set.of(Role.MASTER_DATA, Role.QA, Role.QSO)));

    private final FilingService filings;
    private final AnnualReportService annual;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        add(todos, FilingStatus.REVIEWING, "FILING_REVIEW", "备案资料待审核", "审核通过后才能提交");
        add(todos, FilingStatus.REJECTED, "FILING_FIX", "备案资料待整改", "整改后重新送审");
        add(todos, FilingStatus.APPROVED, "FILING_SUBMIT", "备案资料已审核，待提交", "提交后登记提交日期");
        for (AnnualReportService.ReportView r : annual.pendingReview()) {
            todos.add(new Todo("ANNUAL_REPORT_REVIEW", "年度报告待审核", "warn", r.fgName(), r.fgCode(), r.reportYear() + " 年度，" + r.preparedBy() + " 送审", "/formulas?tab=annual"));
        }
        LocalDate today = time.today();
        LocalDate deadline = AnnualReportRule.deadline(today.getYear());
        List<AnnualReportChecks.Due> due = annual.status(today.getYear()).due();
        if (!due.isEmpty()) {
            boolean late = today.isAfter(deadline);
            todos.add(new Todo("ANNUAL_REPORT_DUE", late ? "普通化妆品年度报告已逾期" : "普通化妆品年度报告待提交", late ? "bad" : "warn", due.size() + " 个成品", "—",
                    today.getYear() + " 年度，截止 " + deadline + "：" + due.stream().limit(3).map(AnnualReportChecks.Due::fgName).collect(Collectors.joining("、"))
                            + (due.size() > 3 ? " 等" : ""), "/formulas?tab=annual"));
        }
        return todos;
    }

    private void add(List<Todo> todos, FilingStatus status, String kind, String title, String hint) {
        for (FilingService.FilingView f : filings.byStatus(status)) {
            todos.add(new Todo(kind, title, "warn", f.fgName(), f.fgCode(), f.filingTypeLabel()
                    + (f.applyKindLabel() == null ? "" : "（" + f.applyKindLabel() + "）") + "，" + hint, "/formulas?tab=filings"));
        }
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
