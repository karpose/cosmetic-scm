package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AppointmentStatus;
import com.cosmetic.scm.domain.DeptDutyResult;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.rules.QsoReportRule;
import com.cosmetic.scm.qms.QsoReportAccess.Receiver;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 质量安全负责人定期评估各部门落实质量安全责任制的情况，结果报告法定代表人（《企业落实化妆品质量安全主体责任监督管理规定》第十二条）。
 * 现任输入密码提交，要覆盖“组织机构”里全部在用部门；没有完全落实的要写整改措施。提交后不能改，录错的作废重做。
 * 签收、可见范围和体系运行报告一样（{@link LegalRepReceipts}、{@link QsoReportAccess}）。规则见 docs/PLM-默认规则.md。
 */
@Service
@RequiredArgsConstructor
public class DeptAssessmentService {

    private final DeptAssessmentRepository assessments;
    private final DeptAssessmentLineRepository lines;
    private final OrgService org;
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

    /** 法规只写“定期”，周期由企业定。 */
    @Value("${scm.qso.dept-assessment-interval-months:12}")
    private int intervalMonths;

    public record LineReq(@NotNull(message = "请选择部门") Long departmentId, @NotNull(message = "请选择每个部门的落实情况") DeptDutyResult result,
                          @NotBlank(message = "请写明各部门识别的风险和问题，没有的写“无”") @Size(max = 1000, message = "风险和问题最多 1000 字") String risks,
                          @Size(max = 1000, message = "整改措施最多 1000 字") String measures) {
    }

    public record SubmitReq(@NotNull(message = "请选择评估期开始日期") LocalDate periodFrom, @NotNull(message = "请选择评估期结束日期") LocalDate periodTo,
                            @NotNull(message = "请选择评估日期") LocalDate assessedOn,
                            @NotBlank(message = "请写明总体评价") @Size(max = 2000, message = "总体评价最多 2000 字") String summary,
                            @NotEmpty(message = "请逐个部门评估") List<@Valid @NotNull(message = "请逐个部门评估") LineReq> lines,
                            @NotBlank(message = "请输入签批密码") String password) {
    }

    public record LineView(Long departmentId, String deptName, String headName, String duties, DeptDutyResult result, String resultLabel, String risks, String measures) {
    }

    /** state：PENDING 待签收、RECEIVED 已签收、VOIDED 已作废。 */
    public record AssessmentView(Long id, String assessNo, String qsoName, LocalDate periodFrom, LocalDate periodTo, LocalDate assessedOn, String summary,
                                 List<LineView> lines, int unfinished, String submittedBy, LocalDateTime submittedAt, LocalDate receivedOn, String receiverTitle,
                                 String receiverName, String receiverOpinion, Boolean receiptOnline, String receivedBy, LocalDateTime receivedAt,
                                 String voidReason, String voidedBy, LocalDateTime voidedAt, String state, String stateLabel) {
    }

    public record Pending(String assessNo, LocalDate assessedOn) {
    }

    /** 截至某天的评估情况，不带评估内容（总览和自查所有内部岗位都能看）。没有现任时 due 为空。 */
    public record Check(LocalDate due, QsoReportRule.State state, LocalDate lastOn, List<Pending> unreceived, String detail) {
        public boolean ok() {
            return state != QsoReportRule.State.OVERDUE && unreceived.isEmpty();
        }
    }

    public record DeptOption(Long id, String name, String headName, String duties) {
    }

    /** signAs：当前账号能以什么身份签收，不能签收的为空。 */
    public record Ledger(List<AssessmentView> assessments, Check check, int intervalMonths, String signAs, LocalDate nextPeriodFrom, List<DeptOption> departments) {
    }

    @Transactional(readOnly = true)
    public Ledger ledger() {
        requireView();
        LocalDate today = time.today();
        DeptAssessment last = assessments.findFirstByVoidedAtIsNullAndAssessedOnLessThanEqualOrderByAssessedOnDescIdDesc(today).orElse(null);
        return new Ledger(views(assessments.findTop300ByOrderByAssessedOnDescIdDesc()), check(today), intervalMonths,
                QsoReportAccess.receiverOf(legalReps, proxies, currentUser.usernameOrSystem(), today).map(Receiver::title).orElse(null),
                last == null || !last.getPeriodTo().isBefore(today) ? null : last.getPeriodTo().plusDays(1),
                org.deptCheck().active().stream().map(d -> new DeptOption(d.id(), d.name(), headName(d), d.duties())).toList());
    }

    @Transactional(readOnly = true)
    public AssessmentView get(Long id) {
        requireView();
        return view(assessments.findById(id).orElseThrow(() -> BizException.notFound("部门责任制评估")));
    }

    @Transactional(readOnly = true)
    public List<AssessmentView> exportRows(LocalDate from, LocalDate to) {
        return views(assessments.findByAssessedOnBetweenOrderByAssessedOnDescIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to));
    }

    /** 总览和自查第 3 项共用。没有现任、没有部门的由任职档案和组织机构的核对提示，这里不重复。 */
    @Transactional(readOnly = true)
    public Check check(LocalDate day) {
        QsoAppointment cur = appointments.findFirstByStatus(AppointmentStatus.ACTIVE).orElse(null);
        DeptAssessment last = assessments.findFirstByVoidedAtIsNullAndAssessedOnLessThanEqualOrderByAssessedOnDescIdDesc(day).orElse(null);
        List<Pending> unreceived = assessments.findByVoidedAtIsNullAndReceivedOnIsNullAndAssessedOnLessThanEqualOrderById(day).stream()
                .map(a -> new Pending(a.getAssessNo(), a.getAssessedOn())).toList();
        LocalDate lastOn = last == null ? null : last.getAssessedOn();
        if (cur == null) {
            return new Check(null, null, lastOn, unreceived, "没有现任质量安全负责人，暂不计算部门责任制评估的截止日。");
        }
        LocalDate due = QsoReportRule.due(lastOn, cur.getAppointedOn(), cur.getActivatedAt() == null ? null : cur.getActivatedAt().toLocalDate(), intervalMonths);
        QsoReportRule.State state = QsoReportRule.state(due, day);
        String detail = (last == null ? "还没有评估过各部门落实质量安全责任制的情况" : "最近一次部门责任制评估 " + last.getAssessNo() + "，" + lastOn)
                + "（周期 " + intervalMonths + " 个月），" + (last == null ? "首次" : "下一次") + "应在 " + due + " 前"
                + (state == QsoReportRule.State.OVERDUE ? "，已逾期。" : "。")
                + (unreceived.isEmpty() ? "" : unreceived.size() + " 份评估还没有法定代表人签收。");
        return new Check(due, state, lastOn, unreceived, detail);
    }

    /** 现任提交。先锁现任任职，和换人串行，也用来查重。 */
    @Transactional
    public AssessmentView submit(SubmitReq req) {
        QsoAppointment cur = qso.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (!cur.getUsername().equals(signer.getUsername())) {
            throw new BizException("只有现任质量安全负责人（" + cur.getPersonName() + "）能提交评估");
        }
        LocalDate today = time.today();
        if (req.periodFrom().isAfter(req.periodTo())) {
            throw new BizException("评估期开始日期不能晚于结束日期");
        }
        if (req.assessedOn().isAfter(today)) {
            throw new BizException("评估日期不能晚于今天");
        }
        if (req.assessedOn().isBefore(req.periodTo())) {
            throw new BizException("评估日期不能早于评估期结束日期");
        }
        if (req.assessedOn().isBefore(cur.getAppointedOn())) {
            throw new BizException("评估日期不能早于您的任职日期 " + cur.getAppointedOn());
        }
        if (assessments.existsByPeriodFromAndPeriodToAndVoidedAtIsNull(req.periodFrom(), req.periodTo())) {
            throw new BizException("评估期 " + req.periodFrom() + " 至 " + req.periodTo() + " 已有一份有效评估；内容有误的先作废再重新提交");
        }
        List<OrgService.DeptView> depts = org.deptCheck().active();
        if (depts.isEmpty()) {
            throw new BizException("还没有登记部门，请先在“组织机构”里登记部门和职责");
        }
        Map<Long, LineReq> filled = new HashMap<>();
        for (LineReq l : req.lines()) {
            if (filled.put(l.departmentId(), l) != null) {
                throw new BizException("同一个部门只能填一行");
            }
        }
        List<String> missing = depts.stream().filter(d -> !filled.containsKey(d.id())).map(OrgService.DeptView::name).toList();
        if (!missing.isEmpty() || filled.size() != depts.size()) {
            throw new BizException(missing.isEmpty() ? "有的部门已停用，请刷新后重新填写" : "还没有评估：" + String.join("、", missing));
        }
        DeptAssessment a = new DeptAssessment();
        a.setAssessNo(docNo.next("PG", today));
        a.setAppointmentId(cur.getId());
        a.setQsoName(cur.getPersonName());
        a.setPeriodFrom(req.periodFrom());
        a.setPeriodTo(req.periodTo());
        a.setAssessedOn(req.assessedOn());
        a.setSummary(req.summary().trim());
        a.setSubmittedBy(signer.getUsername());
        a.setSubmittedAt(time.now());
        assessments.save(a);
        for (OrgService.DeptView d : depts) {
            LineReq l = filled.get(d.id());
            String measures = blankToNull(l.measures());
            if (l.result() != DeptDutyResult.DONE && measures == null) {
                throw new BizException(d.name() + l.result().getLabel() + "，请写明整改措施和期限");
            }
            DeptAssessmentLine x = new DeptAssessmentLine();
            x.setAssessmentId(a.getId());
            x.setDepartmentId(d.id());
            x.setDeptName(d.name());
            x.setHeadName(headName(d));
            x.setDuties(d.duties());
            x.setResult(l.result());
            x.setRisks(l.risks().trim());
            x.setMeasures(measures);
            lines.save(x);
        }
        // 审计里只写部门数，不写评估内容
        audit.log("提交部门责任制评估", a.getAssessNo(), a.getQsoName() + "，评估期 " + a.getPeriodFrom() + " 至 " + a.getPeriodTo() + "，" + depts.size() + " 个部门");
        return view(a);
    }

    @LocksFirst
    @Transactional
    public AssessmentView sign(Long id, QsoReportService.SignReq req) {
        DeptAssessment a = lockPending(id);
        AppUser signer = signature.verify(req.password());
        LocalDate today = time.today();
        receive(a, LegalRepReceipts.online(legalReps, proxies, signer.getUsername(), today, a.getSubmittedBy()), today, req.opinion(), true);
        return view(a);
    }

    @LocksFirst
    @Transactional
    public AssessmentView registerReceipt(Long id, QsoReportService.ReceiptReq req) {
        DeptAssessment a = lockPending(id);
        Receiver who = LegalRepReceipts.paper(legalReps, proxies, req.receivedOn(), req.byProxy(), a.getAssessedOn(), time.today());
        if (!attachments.existsByOwnerTypeAndOwnerId(OwnerType.DEPT_ASSESSMENT, a.getId())) {
            throw new BizException("请先上传" + who.title() + "签字的评估报告扫描件");
        }
        receive(a, who, req.receivedOn(), req.opinion(), false);
        return view(a);
    }

    @LocksFirst
    @Transactional
    public AssessmentView voidAssessment(Long id, QsoReportService.VoidReq req) {
        DeptAssessment a = lock(id);
        if (a.getVoidedAt() != null) {
            throw new BizException("评估 " + a.getAssessNo() + " 已作废");
        }
        a.setVoidReason(req.reason().trim());
        a.setVoidedBy(currentUser.usernameOrSystem());
        a.setVoidedAt(time.now());
        assessments.save(a);
        audit.log("作废部门责任制评估", a.getAssessNo(), "评估期 " + a.getPeriodFrom() + " 至 " + a.getPeriodTo()
                + (a.getReceivedOn() == null ? "，未签收" : "，" + a.getReceiverName() + " 已签收"), a.getVoidReason());
        return view(a);
    }

    private void receive(DeptAssessment a, Receiver who, LocalDate day, String opinion, boolean online) {
        a.setReceivedOn(day);
        a.setReceiverTitle(who.title());
        a.setReceiverName(who.name());
        a.setReceiverOpinion(blankToNull(opinion));
        a.setReceiptOnline(online);
        a.setReceivedBy(currentUser.usernameOrSystem());
        a.setReceivedAt(time.now());
        assessments.save(a);
        audit.log(online ? "签收部门责任制评估" : "登记部门责任制评估签收", a.getAssessNo(), who.title() + " " + who.name() + " " + day + " 签收");
    }

    private DeptAssessment lock(Long id) {
        return assessments.lockById(id).orElseThrow(() -> BizException.notFound("部门责任制评估"));
    }

    private DeptAssessment lockPending(Long id) {
        DeptAssessment a = lock(id);
        if (a.getVoidedAt() != null) {
            throw new BizException("评估 " + a.getAssessNo() + " 已作废，不能签收");
        }
        if (a.getReceivedOn() != null) {
            throw new BizException("评估 " + a.getAssessNo() + " 已由 " + a.getReceiverName() + " 签收");
        }
        return a;
    }

    private void requireView() {
        QsoReportAccess.require(legalReps, proxies, currentUser.usernameOrSystem(), time.today());
    }

    private static String headName(OrgService.DeptView d) {
        return d.head() == null ? null : d.head().name();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private AssessmentView view(DeptAssessment a) {
        return views(List.of(a)).get(0);
    }

    private List<AssessmentView> views(Collection<DeptAssessment> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<LineView>> byId = lines.findByAssessmentIdInOrderById(list.stream().map(DeptAssessment::getId).toList()).stream()
                .collect(Collectors.groupingBy(DeptAssessmentLine::getAssessmentId, Collectors.mapping(l -> new LineView(l.getDepartmentId(), l.getDeptName(), l.getHeadName(),
                        l.getDuties(), l.getResult(), l.getResult().getLabel(), l.getRisks(), l.getMeasures()), Collectors.toList())));
        return list.stream().map(a -> {
            List<LineView> ls = byId.getOrDefault(a.getId(), List.of());
            String state = a.getVoidedAt() != null ? "VOIDED" : a.getReceivedOn() != null ? "RECEIVED" : "PENDING";
            return new AssessmentView(a.getId(), a.getAssessNo(), a.getQsoName(), a.getPeriodFrom(), a.getPeriodTo(), a.getAssessedOn(), a.getSummary(), ls,
                    (int) ls.stream().filter(l -> l.result() != DeptDutyResult.DONE).count(), a.getSubmittedBy(), a.getSubmittedAt(), a.getReceivedOn(),
                    a.getReceiverTitle(), a.getReceiverName(), a.getReceiverOpinion(), a.getReceiptOnline(), a.getReceivedBy(), a.getReceivedAt(), a.getVoidReason(),
                    a.getVoidedBy(), a.getVoidedAt(), state, switch (state) {
                        case "VOIDED" -> "已作废";
                        case "RECEIVED" -> "已签收";
                        default -> "待签收";
                    });
        }).toList();
    }
}
