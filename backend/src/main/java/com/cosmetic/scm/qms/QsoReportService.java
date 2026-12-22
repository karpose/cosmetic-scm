package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AppointmentStatus;
import com.cosmetic.scm.domain.DelegationStatus;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.rules.QsoReportRule;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 质量安全负责人定期以书面报告形式向法定代表人报告质量管理体系运行情况（GMP 第七条、第五十条；检查要点委托生产版第 4 项第 3 点；
 * 主体责任规定第十三条）。现任输入密码提交，内容不能再改；法定代表人（或被委托人）有账号的在系统里签收，
 * 没有账号的打印签字、上传扫描件后登记签收。录错的写原因作废。规则见 docs/PLM-默认规则.md。
 */
@Service
@RequiredArgsConstructor
public class QsoReportService {

    private static final String PROXY_TITLE = "被委托人";

    private final QsoReportRepository reports;
    private final QsoReportFacts facts;
    private final QsoService qso;
    private final QsoAppointmentRepository appointments;
    private final LegalRepRepository legalReps;
    private final LegalRepProxyRepository proxies;
    private final AttachmentRepository attachments;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    @Value("${scm.qso.report-interval-months:6}")
    private int intervalMonths;

    public record SubmitReq(@NotNull(message = "请选择报告期开始日期") LocalDate periodFrom, @NotNull(message = "请选择报告期结束日期") LocalDate periodTo,
                            @NotNull(message = "请选择报告日期") LocalDate reportOn,
                            @NotBlank(message = "请写明质量管理体系运行情况") @Size(max = 2000, message = "体系运行情况最多 2000 字") String operation,
                            @NotBlank(message = "请写明发现的问题和风险，没有的写“无”") @Size(max = 2000, message = "问题和风险最多 2000 字") String problems,
                            @Size(max = 2000, message = "部门责任制评估最多 2000 字") String deptAssessment,
                            @Size(max = 2000, message = "意见建议最多 2000 字") String suggestions,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 本人在系统里签收。 */
    public record SignReq(@Size(max = 500, message = "批示意见最多 500 字") String opinion, @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 按签字的纸质报告登记签收。byProxy：由被委托人签收。 */
    public record ReceiptReq(@NotNull(message = "请选择签收日期") LocalDate receivedOn, boolean byProxy,
                             @Size(max = 500, message = "批示意见最多 500 字") String opinion) {
    }

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 500, message = "作废原因最多 500 字") String reason) {
    }

    /** state：PENDING 待签收、RECEIVED 已签收、VOIDED 已作废。 */
    public record ReportView(Long id, String reportNo, String qsoName, LocalDate periodFrom, LocalDate periodTo, LocalDate reportOn, List<String> systemFacts,
                             String operation, String problems, String deptAssessment, String suggestions, String submittedBy, LocalDateTime submittedAt,
                             LocalDate receivedOn, String receiverTitle, String receiverName, String receiverOpinion, Boolean receiptOnline, String receivedBy,
                             LocalDateTime receivedAt, String voidReason, String voidedBy, LocalDateTime voidedAt, String state, String stateLabel) {
    }

    /** 截至某天的报告情况。没有现任时 due 为空。 */
    public record Check(LocalDate due, QsoReportRule.State state, ReportView last, List<ReportView> unreceived, String detail) {
        public boolean ok() {
            return state == null || state != QsoReportRule.State.OVERDUE && unreceived.isEmpty();
        }
    }

    /** signAs：当前账号能以什么身份签收（法定代表人、被委托人），不能签收的为空。 */
    public record Ledger(List<ReportView> reports, Check check, int intervalMonths, String signAs, LocalDate nextPeriodFrom) {
    }

    private record Receiver(String title, String name) {
    }

    @Transactional(readOnly = true)
    public Ledger ledger() {
        LocalDate today = time.today();
        Check check = check(today);
        String signAs = receiverOf(currentUser.usernameOrSystem(), today).map(Receiver::title).orElse(null);
        LocalDate next = check.last() == null || !check.last().periodTo().isBefore(today) ? null : check.last().periodTo().plusDays(1);
        return new Ledger(reports.findTop300ByOrderByReportOnDescIdDesc().stream().map(QsoReportService::view).toList(), check, intervalMonths, signAs, next);
    }

    @Transactional(readOnly = true)
    public ReportView get(Long id) {
        return view(reports.findById(id).orElseThrow(() -> BizException.notFound("质量管理体系运行报告")));
    }

    @Transactional(readOnly = true)
    public List<String> facts(LocalDate from, LocalDate to) {
        requirePeriod(from, to);
        return facts.lines(from, to);
    }

    @Transactional(readOnly = true)
    public List<ReportView> exportRows(LocalDate from, LocalDate to) {
        return reports.findByReportOnBetweenOrderByReportOnDescIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to).stream()
                .map(QsoReportService::view).toList();
    }

    /** 总览和自查第 4 项共用。没有现任的由任职档案的核对提示，这里不重复。 */
    @Transactional(readOnly = true)
    public Check check(LocalDate day) {
        QsoAppointment cur = appointments.findFirstByStatus(AppointmentStatus.ACTIVE).orElse(null);
        QsoReport last = reports.findFirstByVoidedAtIsNullAndReportOnLessThanEqualOrderByReportOnDescIdDesc(day).orElse(null);
        List<ReportView> unreceived = reports.findByVoidedAtIsNullAndReceivedOnIsNullAndReportOnLessThanEqualOrderById(day).stream()
                .map(QsoReportService::view).toList();
        if (cur == null) {
            return new Check(null, null, last == null ? null : view(last), unreceived, "没有现任质量安全负责人，暂不计算报告截止日。");
        }
        LocalDate due = QsoReportRule.due(last == null ? null : last.getReportOn(), cur.getAppointedOn(),
                cur.getActivatedAt() == null ? null : cur.getActivatedAt().toLocalDate(), intervalMonths);
        QsoReportRule.State state = QsoReportRule.state(due, day);
        String detail = (last == null ? "还没有向法定代表人书面报告过质量管理体系运行情况" : "最近一份书面报告 " + last.getReportNo() + "，" + last.getReportOn() + " 报告")
                + "（周期 " + intervalMonths + " 个月），" + (last == null ? "首份" : "下一份") + "应在 " + due + " 前报告"
                + (state == QsoReportRule.State.OVERDUE ? "，已逾期。" : "。")
                + (unreceived.isEmpty() ? "" : unreceived.size() + " 份报告还没有法定代表人签收。");
        return new Check(due, state, last == null ? null : view(last), unreceived, detail);
    }

    /** 现任提交报告。先锁现任任职，和换人串行，也用来查重。 */
    @Transactional
    public ReportView submit(SubmitReq req) {
        QsoAppointment cur = qso.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (!cur.getUsername().equals(signer.getUsername())) {
            throw new BizException("只有现任质量安全负责人（" + cur.getPersonName() + "）能提交报告");
        }
        requirePeriod(req.periodFrom(), req.periodTo());
        if (req.reportOn().isAfter(time.today())) {
            throw new BizException("报告日期不能晚于今天");
        }
        if (req.reportOn().isBefore(cur.getAppointedOn())) {
            throw new BizException("报告日期不能早于您的任职日期 " + cur.getAppointedOn());
        }
        if (req.reportOn().isBefore(req.periodTo())) {
            throw new BizException("报告日期不能早于报告期结束日期");
        }
        if (reports.existsByPeriodFromAndPeriodToAndVoidedAtIsNull(req.periodFrom(), req.periodTo())) {
            throw new BizException("报告期 " + req.periodFrom() + " 至 " + req.periodTo() + " 已有一份有效报告；内容有误的先作废再重新提交");
        }
        QsoReport r = new QsoReport();
        r.setReportNo(docNo.next("TB", time.today()));
        r.setAppointmentId(cur.getId());
        r.setQsoName(cur.getPersonName());
        r.setPeriodFrom(req.periodFrom());
        r.setPeriodTo(req.periodTo());
        r.setReportOn(req.reportOn());
        r.setSystemFacts(String.join("\n", facts.lines(req.periodFrom(), req.periodTo())));
        r.setOperation(req.operation().trim());
        r.setProblems(req.problems().trim());
        r.setDeptAssessment(blankToNull(req.deptAssessment()));
        r.setSuggestions(blankToNull(req.suggestions()));
        r.setSubmittedBy(signer.getUsername());
        r.setSubmittedAt(time.now());
        reports.save(r);
        audit.log("提交质量管理体系运行报告", r.getReportNo(), r.getQsoName() + "，报告期 " + r.getPeriodFrom() + " 至 " + r.getPeriodTo() + "，" + r.getReportOn() + " 报告");
        return view(r);
    }

    /** 法定代表人或生效中的被委托人用自己的账号签收，签收日期是今天。 */
    @LocksFirst
    @Transactional
    public ReportView sign(Long id, SignReq req) {
        QsoReport r = lockPending(id);
        AppUser signer = signature.verify(req.password());
        LocalDate today = time.today();
        Receiver who = receiverOf(signer.getUsername(), today)
                .orElseThrow(() -> new BizException("只有在任的法定代表人或生效中的被委托人能签收；他们没有关联系统账号的，请打印签字后上传扫描件，再登记签收"));
        if (signer.getUsername().equals(r.getSubmittedBy())) {
            throw new BizException("签收人不能是报告人");
        }
        receive(r, who, today, req.opinion(), true);
        return view(r);
    }

    /** 管理员或质量安全负责人按签字的纸质报告登记签收，要先上传扫描件。 */
    @LocksFirst
    @Transactional
    public ReportView registerReceipt(Long id, ReceiptReq req) {
        QsoReport r = lockPending(id);
        LocalDate day = req.receivedOn();
        if (day.isAfter(time.today())) {
            throw new BizException("签收日期不能晚于今天");
        }
        if (day.isBefore(r.getReportOn())) {
            throw new BizException("签收日期不能早于报告日期 " + r.getReportOn());
        }
        Receiver who = (req.byProxy() ? proxyOn(day).map(p -> new Receiver(PROXY_TITLE, p.getPersonName()))
                : repOn(day).map(p -> new Receiver(p.getTitle().getLabel(), p.getPersonName())))
                .orElseThrow(() -> new BizException(day + " 没有在任的" + (req.byProxy() ? "被委托人" : "法定代表人") + "，请先在“组织机构”里登记，或核对签收日期"));
        if (!attachments.existsByOwnerTypeAndOwnerId(OwnerType.QSO_REPORT, r.getId())) {
            throw new BizException("请先上传" + who.title() + "签字的报告扫描件");
        }
        receive(r, who, day, req.opinion(), false);
        return view(r);
    }

    @LocksFirst
    @Transactional
    public ReportView voidReport(Long id, VoidReq req) {
        QsoReport r = lock(id);
        if (r.getVoidedAt() != null) {
            throw new BizException("报告 " + r.getReportNo() + " 已作废");
        }
        r.setVoidReason(req.reason().trim());
        r.setVoidedBy(currentUser.usernameOrSystem());
        r.setVoidedAt(time.now());
        reports.save(r);
        audit.log("作废质量管理体系运行报告", r.getReportNo(), "报告期 " + r.getPeriodFrom() + " 至 " + r.getPeriodTo()
                + (r.getReceivedOn() == null ? "，未签收" : "，" + r.getReceiverName() + " 已签收"), r.getVoidReason());
        return view(r);
    }

    private void receive(QsoReport r, Receiver who, LocalDate day, String opinion, boolean online) {
        r.setReceivedOn(day);
        r.setReceiverTitle(who.title());
        r.setReceiverName(who.name());
        r.setReceiverOpinion(blankToNull(opinion));
        r.setReceiptOnline(online);
        r.setReceivedBy(currentUser.usernameOrSystem());
        r.setReceivedAt(time.now());
        reports.save(r);
        audit.log(online ? "签收质量管理体系运行报告" : "登记质量管理体系运行报告签收", r.getReportNo(), who.title() + " " + who.name() + " " + day + " 签收",
                r.getReceiverOpinion());
    }

    private QsoReport lock(Long id) {
        return reports.lockById(id).orElseThrow(() -> BizException.notFound("质量管理体系运行报告"));
    }

    private QsoReport lockPending(Long id) {
        QsoReport r = lock(id);
        if (r.getVoidedAt() != null) {
            throw new BizException("报告 " + r.getReportNo() + " 已作废，不能签收");
        }
        if (r.getReceivedOn() != null) {
            throw new BizException("报告 " + r.getReportNo() + " 已由 " + r.getReceiverName() + " 签收");
        }
        return r;
    }

    private void requirePeriod(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BizException("报告期开始日期不能晚于结束日期");
        }
        if (to.isAfter(time.today())) {
            throw new BizException("报告期结束日期不能晚于今天");
        }
        if (from.getYear() < 2000) {
            throw new BizException("请核对报告期开始日期");
        }
    }

    /** 这个账号今天能以什么身份签收：在任法定代表人优先，其次生效中的被委托人。 */
    private Optional<Receiver> receiverOf(String username, LocalDate today) {
        Optional<Receiver> rep = legalReps.findFirstByStatus(AppointmentStatus.ACTIVE).filter(p -> username.equals(p.getUsername()))
                .map(p -> new Receiver(p.getTitle().getLabel(), p.getPersonName()));
        return rep.isPresent() ? rep : proxies.findByStatus(DelegationStatus.ACTIVE).stream()
                .filter(p -> username.equals(p.getUsername()) && covers(p, today)).findFirst().map(p -> new Receiver(PROXY_TITLE, p.getPersonName()));
    }

    /** 那天在任的法定代表人；换人当天前后任都算，取新任。 */
    private Optional<LegalRep> repOn(LocalDate day) {
        return legalReps.findAllByOrderByIdDesc().stream()
                .filter(p -> !day.isBefore(p.getAppointedOn()) && (p.getEndedOn() == null || !day.isAfter(p.getEndedOn()))).findFirst();
    }

    private Optional<LegalRepProxy> proxyOn(LocalDate day) {
        return proxies.findAllByOrderByIdDesc().stream().filter(p -> covers(p, day)).findFirst();
    }

    private static boolean covers(LegalRepProxy p, LocalDate day) {
        return !day.isBefore(p.getValidFrom()) && (p.getValidTo() == null || !day.isAfter(p.getValidTo()))
                && (p.getRevokedAt() == null || !day.isAfter(p.getRevokedAt().toLocalDate()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static ReportView view(QsoReport r) {
        String state = r.getVoidedAt() != null ? "VOIDED" : r.getReceivedOn() != null ? "RECEIVED" : "PENDING";
        List<String> lines = r.getSystemFacts().lines().toList();
        return new ReportView(r.getId(), r.getReportNo(), r.getQsoName(), r.getPeriodFrom(), r.getPeriodTo(), r.getReportOn(), lines, r.getOperation(),
                r.getProblems(), r.getDeptAssessment(), r.getSuggestions(), r.getSubmittedBy(), r.getSubmittedAt(), r.getReceivedOn(), r.getReceiverTitle(),
                r.getReceiverName(), r.getReceiverOpinion(), r.getReceiptOnline(), r.getReceivedBy(), r.getReceivedAt(), r.getVoidReason(), r.getVoidedBy(),
                r.getVoidedAt(), state, switch (state) {
                    case "VOIDED" -> "已作废";
                    case "RECEIVED" -> "已签收";
                    default -> "待签收";
                });
    }
}
