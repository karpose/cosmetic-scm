package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.domain.rules.AnnualReportRule;
import com.cosmetic.scm.domain.rules.RegistrationRule.Coverage;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.production.MfgOrderRepository;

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
            Map.entry("FILING_FACTORY", Set.of(Role.MASTER_DATA, Role.QA, Role.QSO)),
            Map.entry("ANNUAL_REPORT_REVIEW", Set.of(Role.QSO)),
            Map.entry("ANNUAL_REPORT_DUE", Set.of(Role.MASTER_DATA, Role.QA, Role.QSO)));

    private final FilingService filings;
    private final AnnualReportService annual;
    private final ProductFilingRepository filingRows;
    private final FilingFactoryRepository factories;
    private final MfgOrderRepository orders;
    private final BatchRepository batches;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        add(todos, FilingStatus.REVIEWING, "FILING_REVIEW", "备案资料待审核", "审核通过后才能提交");
        add(todos, FilingStatus.REJECTED, "FILING_FIX", "备案资料待整改", "整改后重新送审");
        add(todos, FilingStatus.APPROVED, "FILING_SUBMIT", "备案资料已审核，待提交", "提交后登记提交日期");
        factories(todos);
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

    /** 没完工的生产单、待上市放行的批次，生产方不在现行注册备案填报的生产企业里，或者还没登记填报了哪几家。每个成品和生产方一条。 */
    private void factories(List<Todo> todos) {
        record Pair(Long fg, Long factory) {
        }
        Set<Pair> pairs = new LinkedHashSet<>();
        orders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED)).forEach(m -> pairs.add(new Pair(m.getProductId(), m.getFactoryId())));
        batches.findByStatusInOrderByIdDesc(List.of(BatchStatus.PENDING_RELEASE)).stream().filter(b -> b.getSourceType() == SourceType.MO && b.getPartnerId() != null)
                .forEach(b -> pairs.add(new Pair(b.getItemId(), b.getPartnerId())));
        Map<Long, ProductRegistrations.Status> status = ProductRegistrations.of(filingRows, pairs.stream().map(Pair::fg).collect(Collectors.toSet()), time.today());
        Map<Long, Set<Long>> listed = FilingFactories.load(factories, status.values().stream().map(ProductRegistrations.Status::filingId).toList());
        Set<Long> unknown = new LinkedHashSet<>();
        for (Pair p : pairs) {
            ProductRegistrations.Status s = status.get(p.fg());
            Coverage c = FilingFactories.coverage(s, listed, p.factory());
            Item fg = lookup.item(p.fg());
            if (c == Coverage.NOT_COVERED) {
                todos.add(new Todo("FILING_FACTORY", "生产方不在备案的生产企业里", "bad", fg.getName(), fg.getCode(), lookup.partner(p.factory()).getName() + " 不在 " + s.filed().filingNo()
                        + " 填报的生产企业里，变更完成前" + (s.filed().special() ? "不能生产" : "不能上市放行"), "/formulas?tab=filings"));
            } else if (c == Coverage.UNKNOWN && unknown.add(p.fg())) {
                todos.add(new Todo("FILING_FACTORY", "备案没有登记生产企业", "warn", fg.getName(), fg.getCode(), s.filed().filingNo() + "，照备案凭证补登后才能核对", "/formulas?tab=filings"));
            }
        }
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
