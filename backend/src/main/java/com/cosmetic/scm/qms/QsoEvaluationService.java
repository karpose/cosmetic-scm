package com.cosmetic.scm.qms;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AppointmentStatus;
import com.cosmetic.scm.domain.rules.QsoReportRule;
import com.cosmetic.scm.domain.rules.QsoTrainingRule;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.staff.TrainingAttendeeRepository;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 企业对质量安全负责人履职能力和履行职责情况的考核评估，以及每年不少于 40 学时的学习培训
 * （主体责任规定第二十一、二十二、二十四条）。管理员按考核结果登记，现任不能登记对自己的考核；登记后不能改，录错写原因作废。
 * 学时取培训档案里关联了现任账号的那位从业人员。能看的人和书面报告一样（QsoReportAccess）。
 */
@Service
@RequiredArgsConstructor
public class QsoEvaluationService {

    private final QsoEvaluationRepository evaluations;
    private final QsoAppointmentRepository appointments;
    private final QsoService qso;
    private final LegalRepRepository legalReps;
    private final LegalRepProxyRepository proxies;
    private final TrainingAttendeeRepository attendees;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    @Value("${scm.qso.evaluation-interval-months:12}")
    private int intervalMonths;

    public record EvaluateReq(@NotNull(message = "请选择考核日期") LocalDate evaluatedOn,
                              @NotBlank(message = "请填写考核人") @Size(max = 60, message = "考核人最多 60 字") String evaluator,
                              @NotBlank(message = "请写明履职能力") @Size(max = 1000, message = "履职能力最多 1000 字") String ability,
                              @NotBlank(message = "请写明履行职责情况") @Size(max = 1000, message = "履行职责情况最多 1000 字") String performance,
                              @NotNull(message = "请选择考核结论") Boolean qualified,
                              @Size(max = 500, message = "采取的措施最多 500 字") String measures) {
    }

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 500, message = "作废原因最多 500 字") String reason) {
    }

    public record EvaluationView(Long id, String evalNo, String qsoName, LocalDate evaluatedOn, String evaluator, String ability, String performance,
                                 BigDecimal trainingHours, boolean qualified, String measures, String createdBy, LocalDateTime createdAt, String voidReason,
                                 String voidedBy, LocalDateTime voidedAt) {
    }

    /**
     * 截至某天的考核和学时。没有现任时 due、state 为空。unqualified：最近一次结论不符合要求，要重新考核。
     * hours：当年累计学时；lastYearShort：最近一个完整年度不够 40 学时（那年 1 月 1 日前已任职的才算）。detail 不带考核结论的内容。
     */
    public record Check(LocalDate due, QsoReportRule.State state, boolean unqualified, String detail, BigDecimal hours, boolean lastYearShort, String lastYearDetail) {
        public boolean ok() {
            return state != QsoReportRule.State.OVERDUE && !unqualified;
        }
    }

    public record Ledger(List<EvaluationView> evaluations, Check check, int intervalMonths, BigDecimal requiredHours, String qsoName) {
    }

    @Transactional(readOnly = true)
    public Ledger ledger() {
        QsoReportAccess.require(legalReps, proxies, currentUser.usernameOrSystem(), time.today());
        return new Ledger(evaluations.findTop300ByOrderByEvaluatedOnDescIdDesc().stream().map(QsoEvaluationService::view).toList(), check(time.today()),
                intervalMonths, QsoTrainingRule.REQUIRED_HOURS, appointments.findFirstByStatus(AppointmentStatus.ACTIVE).map(QsoAppointment::getPersonName).orElse(null));
    }

    @Transactional(readOnly = true)
    public List<EvaluationView> exportRows(LocalDate from, LocalDate to) {
        return evaluations.findByEvaluatedOnBetweenOrderByEvaluatedOnDescIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to)
                .stream().map(QsoEvaluationService::view).toList();
    }

    /** 页面、总览和自查第 4 项共用。 */
    @Transactional(readOnly = true)
    public Check check(LocalDate day) {
        QsoAppointment cur = appointments.findFirstByStatus(AppointmentStatus.ACTIVE).orElse(null);
        if (cur == null) {
            return new Check(null, null, false, "没有现任质量安全负责人，暂不核对考核评估和学时。", BigDecimal.ZERO, false, "");
        }
        QsoEvaluation last = evaluations.findFirstByAppointmentIdAndVoidedAtIsNullAndEvaluatedOnLessThanEqualOrderByEvaluatedOnDescIdDesc(cur.getId(), day).orElse(null);
        LocalDate due = QsoReportRule.due(last == null ? null : last.getEvaluatedOn(), cur.getAppointedOn(),
                cur.getActivatedAt() == null ? null : cur.getActivatedAt().toLocalDate(), intervalMonths);
        QsoReportRule.State state = QsoReportRule.state(due, day);
        boolean unqualified = last != null && !last.isQualified();
        String detail = (last == null ? "还没有对现任质量安全负责人考核评估过" : "最近一次考核评估 " + last.getEvaluatedOn()) + "（周期 " + intervalMonths + " 个月），"
                + (last == null ? "首次" : "下一次") + "应在 " + due + " 前" + (state == QsoReportRule.State.OVERDUE ? "，已逾期。" : "。")
                + (unqualified ? "最近一次有后续措施，落实后要重新考核。" : "");
        int year = QsoTrainingRule.lastFullYear(day);
        LocalDate start = LocalDate.of(year, 1, 1);
        BigDecimal lastYear = hours(cur.getUsername(), start, start.plusYears(1).minusDays(1));
        boolean judged = !cur.getAppointedOn().isAfter(start);
        boolean lacking = judged && QsoTrainingRule.shortage(lastYear).signum() > 0;
        String text = year + " 年登记的学习培训 " + lastYear.stripTrailingZeros().toPlainString() + " 学时"
                + (lacking ? "，不足 40 学时。" : judged ? "，达到 40 学时。" : "，那年没有任满一年，请人工判断。");
        return new Check(due, state, unqualified, detail, hours(cur.getUsername(), LocalDate.of(day.getYear(), 1, 1), day), lacking, text);
    }

    private BigDecimal hours(String username, LocalDate from, LocalDate to) {
        BigDecimal h = attendees.sumHours(username, from, to);
        return h == null ? BigDecimal.ZERO : h;
    }

    /** 先锁现任任职，和换人串行，也用来查重。 */
    @Transactional
    public EvaluationView register(EvaluateReq req) {
        QsoAppointment cur = qso.lockCurrent();
        String me = currentUser.usernameOrSystem();
        String evaluator = req.evaluator().trim();
        if (cur.getUsername().equals(me) || evaluator.equals(cur.getPersonName())) {
            throw new BizException("质量安全负责人不能考核自己，请由法定代表人或企业指定的人考核，另一位管理员登记");
        }
        LocalDate on = req.evaluatedOn();
        if (on.isAfter(time.today())) {
            throw new BizException("考核日期不能晚于今天");
        }
        if (on.isBefore(cur.getAppointedOn())) {
            throw new BizException("考核日期不能早于现任的任职日期 " + cur.getAppointedOn());
        }
        String measures = req.measures() == null || req.measures().isBlank() ? null : req.measures().trim();
        if (!req.qualified() && measures == null) {
            throw new BizException("结论不符合要求的，请写明法定代表人采取的措施（督促改进、更换等）");
        }
        if (evaluations.existsByAppointmentIdAndEvaluatedOnAndVoidedAtIsNull(cur.getId(), on)) {
            throw new BizException(on + " 已登记过考核评估；录错的先作废再重新登记");
        }
        QsoEvaluation e = new QsoEvaluation();
        e.setEvalNo(docNo.next("KH", time.today()));
        e.setAppointmentId(cur.getId());
        e.setQsoName(cur.getPersonName());
        e.setEvaluatedOn(on);
        e.setEvaluator(evaluator);
        e.setAbility(req.ability().trim());
        e.setPerformance(req.performance().trim());
        e.setTrainingHours(hours(cur.getUsername(), LocalDate.of(on.getYear(), 1, 1), on));
        e.setQualified(req.qualified());
        e.setMeasures(measures);
        e.setCreatedBy(me);
        e.setCreatedAt(time.now());
        evaluations.save(e);
        audit.log("登记质量安全负责人考核评估", e.getEvalNo(), e.getQsoName() + "，" + on + "，考核人 " + e.getEvaluator() + "，" + (e.isQualified() ? "符合要求" : "不符合要求"), measures);
        return view(e);
    }

    @LocksFirst
    @Transactional
    public EvaluationView voidEvaluation(Long id, VoidReq req) {
        QsoEvaluation e = evaluations.lockById(id).orElseThrow(() -> BizException.notFound("考核评估"));
        if (e.getVoidedAt() != null) {
            throw new BizException("考核评估 " + e.getEvalNo() + " 已作废");
        }
        String me = currentUser.usernameOrSystem();
        if (appointments.findById(e.getAppointmentId()).filter(a -> a.getUsername().equals(me)).isPresent()) {
            throw new BizException("不能作废对自己的考核评估，请由另一位管理员办理");
        }
        e.setVoidReason(req.reason().trim());
        e.setVoidedBy(me);
        e.setVoidedAt(time.now());
        evaluations.save(e);
        audit.log("作废质量安全负责人考核评估", e.getEvalNo(), e.getQsoName() + "，" + e.getEvaluatedOn(), e.getVoidReason());
        return view(e);
    }

    private static EvaluationView view(QsoEvaluation e) {
        return new EvaluationView(e.getId(), e.getEvalNo(), e.getQsoName(), e.getEvaluatedOn(), e.getEvaluator(), e.getAbility(), e.getPerformance(),
                e.getTrainingHours(), e.isQualified(), e.getMeasures(), e.getCreatedBy(), e.getCreatedAt(), e.getVoidReason(), e.getVoidedBy(), e.getVoidedAt());
    }
}
