package com.cosmetic.scm.staff;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.TrainingCategory;
import com.cosmetic.scm.domain.TrainingKind;
import com.cosmetic.scm.domain.TrainingMethod;
import com.cosmetic.scm.domain.TrainingPlanStatus;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 培训计划和培训档案（GMP 第十条；检查要点委托生产版第 11 项第 4 点）。计划一年一份，含入职培训和年度培训，
 * 编制 → 提交 → 质量安全负责人批准（不能批准自己提交的）；批准后要改，写原因转为调整，再重新批准。
 * 培训记录包括人员、时间、内容、方式和考核情况，登记后不能改，录错作废重登。
 */
@Service
@RequiredArgsConstructor
public class TrainingService {

    /** 一次培训最多登记多少人。 */
    static final int MAX_ATTENDEES = 200;

    private final TrainingPlanRepository plans;
    private final TrainingPlanItemRepository items;
    private final TrainingSessionRepository sessions;
    private final TrainingAttendeeRepository attendees;
    private final StaffMemberRepository staff;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record PlanReq(@NotNull(message = "请选择年份") Integer planYear) {
    }

    public record ItemReq(@NotNull(message = "请选择入职培训或年度培训") TrainingKind kind, @NotNull(message = "请选择内容类别") TrainingCategory category,
                          @NotBlank(message = "请填写培训主题") @Size(max = 100, message = "培训主题最多 100 字") String topic,
                          @NotBlank(message = "请填写培训对象") @Size(max = 200, message = "培训对象最多 200 字") String audience, LocalDate dueOn,
                          @NotNull(message = "请填写学时") @DecimalMin(value = "0.1", message = "学时要大于 0")
                          @Digits(integer = 3, fraction = 1, message = "学时最多 1 位小数") BigDecimal hours) {
    }

    public record ReasonReq(@NotBlank(message = "请写明原因") @Size(max = 500, message = "原因最多 500 字") String reason) {
    }

    public record ApproveReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    /** passed 为空表示没有考核，入职和调岗培训必须有考核结果。 */
    public record AttendeeReq(@NotNull(message = "请选择参加人员") Long staffId, Boolean passed, @Size(max = 60, message = "成绩最多 60 字") String score) {
    }

    public record SessionReq(Long planItemId, @NotNull(message = "请选择培训类型") TrainingKind kind, @NotNull(message = "请选择内容类别") TrainingCategory category,
                             @NotBlank(message = "请填写培训主题") @Size(max = 100, message = "培训主题最多 100 字") String topic,
                             @NotBlank(message = "请填写培训内容") @Size(max = 1000, message = "培训内容最多 1000 字") String content,
                             @NotNull(message = "请选择培训方式") TrainingMethod method, @NotNull(message = "请选择培训日期") LocalDate trainedOn,
                             @NotNull(message = "请填写学时") @DecimalMin(value = "0.1", message = "学时要大于 0")
                             @Digits(integer = 3, fraction = 1, message = "学时最多 1 位小数") BigDecimal hours,
                             @NotBlank(message = "请填写讲师或培训机构") @Size(max = 100, message = "讲师或培训机构最多 100 字") String trainer,
                             @Size(max = 100, message = "考核方式最多 100 字") String assessMethod,
                             @Size(max = 60, message = "培训岗位最多 60 字") String targetPost,
                             @NotEmpty(message = "请至少选一位参加人员") @Size(max = MAX_ATTENDEES, message = "一次最多登记 200 人，请分批登记") List<@Valid @NotNull AttendeeReq> attendees) {
    }

    public record ItemView(Long id, TrainingKind kind, String kindLabel, TrainingCategory category, String categoryLabel, String topic, String audience,
                           LocalDate dueOn, BigDecimal hours, boolean done, boolean overdue) {
    }

    /** gaps：计划里没有覆盖到的（法律知识、专业知识、操作技能、入职培训、年度培训），只提示不拦提交。 */
    public record PlanView(Long id, int planYear, int versionNo, TrainingPlanStatus status, String statusLabel, String note, String createdBy,
                           String submittedBy, LocalDateTime submittedAt, String approvedBy, LocalDateTime approvedAt, List<ItemView> items, List<String> gaps) {
    }

    public record AttendeeView(Long staffId, String name, String postName, Boolean passed, String score) {
    }

    public record SessionView(Long id, String sessionNo, Long planItemId, TrainingKind kind, String kindLabel, TrainingCategory category, String categoryLabel,
                              String topic, String content, TrainingMethod method, String methodLabel, LocalDate trainedOn, BigDecimal hours, String trainer,
                              String assessMethod, String targetPost, List<AttendeeView> attendees, String createdBy, LocalDateTime createdAt,
                              String voidReason, String voidedBy, LocalDateTime voidedAt) {
    }

    public record Option(String code, String label) {
    }

    public record Ledger(List<PlanView> plans, List<SessionView> sessions, List<Option> kinds, List<Option> categories, List<Option> methods) {
    }

    // ---------- 查询 ----------

    @Transactional(readOnly = true)
    public Ledger ledger() {
        return new Ledger(planViews(plans.findAllByOrderByPlanYearDesc()), sessionViews(sessions.findTop300ByOrderByTrainedOnDescIdDesc()),
                Arrays.stream(TrainingKind.values()).map(k -> new Option(k.name(), k.getLabel())).toList(),
                Arrays.stream(TrainingCategory.values()).map(k -> new Option(k.name(), k.getLabel())).toList(),
                Arrays.stream(TrainingMethod.values()).map(k -> new Option(k.name(), k.getLabel())).toList());
    }

    @Transactional(readOnly = true)
    public List<PlanView> exportPlans() {
        return planViews(plans.findAllByOrderByPlanYearDesc());
    }

    @Transactional(readOnly = true)
    public List<SessionView> exportSessions(LocalDate from, LocalDate to) {
        return sessionViews(sessions.findByTrainedOnBetweenOrderByTrainedOnDescIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to));
    }

    // ---------- 计划 ----------

    @Transactional
    public PlanView createPlan(PlanReq req) {
        int thisYear = time.today().getYear();
        if (req.planYear() < 2020 || req.planYear() > thisYear + 1) {
            throw new BizException("计划年份要在 2020 到 " + (thisYear + 1) + " 之间");
        }
        if (plans.existsByPlanYear(req.planYear())) {
            throw new BizException(req.planYear() + " 年的培训计划已存在，请在原计划上修改");
        }
        TrainingPlan p = new TrainingPlan();
        p.setPlanYear(req.planYear());
        p.setVersionNo(1);
        p.setStatus(TrainingPlanStatus.DRAFT);
        p.setCreatedBy(currentUser.usernameOrSystem());
        p.setCreatedAt(time.now());
        try {
            plans.saveAndFlush(p);
        } catch (DataIntegrityViolationException e) {
            throw new BizException(req.planYear() + " 年的培训计划刚刚被别人建了，请刷新");
        }
        audit.log("编制培训计划", ref(p), "新建");
        return view(p);
    }

    @LocksFirst
    @Transactional
    public PlanView addItem(Long planId, ItemReq req) {
        TrainingPlan p = lockDraft(planId);
        if (req.kind() != TrainingKind.ONBOARD && req.kind() != TrainingKind.ANNUAL) {
            throw new BizException("计划里只列入职培训和年度培训，调岗和其他培训直接登记培训记录");
        }
        if (req.kind() == TrainingKind.ANNUAL && (req.dueOn() == null || req.dueOn().getYear() != p.getPlanYear())) {
            throw new BizException("年度培训要填计划完成日期，且在 " + p.getPlanYear() + " 年内");
        }
        TrainingPlanItem i = new TrainingPlanItem();
        i.setPlanId(planId);
        i.setKind(req.kind());
        i.setCategory(req.category());
        i.setTopic(req.topic().trim());
        i.setAudience(req.audience().trim());
        i.setDueOn(req.kind() == TrainingKind.ANNUAL ? req.dueOn() : null);
        i.setHours(req.hours());
        items.save(i);
        audit.log("培训计划加项", ref(p), describe(i));
        return view(p);
    }

    @LocksFirst
    @Transactional
    public PlanView removeItem(Long planId, Long itemId) {
        TrainingPlan p = lockDraft(planId);
        TrainingPlanItem i = items.findByIdAndPlanId(itemId, planId).orElseThrow(() -> BizException.notFound("培训计划项"));
        if (sessions.existsByPlanItemId(itemId)) {
            throw new BizException("“" + i.getTopic() + "”已经登记过培训记录，不能从计划里去掉");
        }
        items.delete(i);
        items.flush();
        audit.log("培训计划去掉一项", ref(p), describe(i));
        return view(p);
    }

    @LocksFirst
    @Transactional
    public PlanView submit(Long planId) {
        TrainingPlan p = lockDraft(planId);
        if (items.findByPlanIdInOrderById(List.of(planId)).isEmpty()) {
            throw new BizException("计划里还没有培训项目，请先添加");
        }
        p.setStatus(TrainingPlanStatus.SUBMITTED);
        p.setSubmittedBy(currentUser.usernameOrSystem());
        p.setSubmittedAt(time.now());
        plans.save(p);
        audit.log("提交培训计划", ref(p), "待质量安全负责人批准");
        return view(p);
    }

    @LocksFirst
    @Transactional
    public PlanView approve(Long planId, ApproveReq req) {
        TrainingPlan p = lockSubmitted(planId);
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(p.getSubmittedBy())) {
            throw new BizException("批准人不能是提交人");
        }
        p.setStatus(TrainingPlanStatus.APPROVED);
        p.setApprovedBy(signer.getUsername());
        p.setApprovedAt(time.now());
        p.setNote(null);
        plans.save(p);
        audit.log("批准培训计划", ref(p), items.findByPlanIdInOrderById(List.of(planId)).size() + " 项");
        return view(p);
    }

    @LocksFirst
    @Transactional
    public PlanView sendBack(Long planId, ReasonReq req) {
        TrainingPlan p = lockSubmitted(planId);
        p.setStatus(TrainingPlanStatus.DRAFT);
        p.setNote("退回：" + cut(req.reason().trim()));
        plans.save(p);
        audit.log("退回培训计划", ref(p), null, req.reason().trim());
        return view(p);
    }

    /** 批准后要改：版本加 1，回到编制中，改完重新提交批准。 */
    @LocksFirst
    @Transactional
    public PlanView adjust(Long planId, ReasonReq req) {
        TrainingPlan p = lockPlan(planId);
        if (p.getStatus() != TrainingPlanStatus.APPROVED) {
            throw new BizException("计划当前为" + p.getStatus().getLabel() + "，不用转为调整");
        }
        p.setVersionNo(p.getVersionNo() + 1);
        p.setStatus(TrainingPlanStatus.DRAFT);
        p.setNote("调整：" + cut(req.reason().trim()));
        plans.save(p);
        audit.log("调整培训计划", ref(p), "原计划转为调整，改完要重新批准", req.reason().trim());
        return view(p);
    }

    // ---------- 培训记录 ----------

    /** 对应计划项的，先锁计划（和计划调整、去掉计划项串行）。没有对应计划项的没有主记录可锁，不标 @LocksFirst。 */
    @Transactional
    public SessionView register(SessionReq req) {
        TrainingPlanItem item = null;
        if (req.planItemId() != null) {
            Long planId = plans.findIdByItemId(req.planItemId()).orElseThrow(() -> BizException.notFound("培训计划项"));
            TrainingPlan p = lockPlan(planId);
            item = items.findByIdAndPlanId(req.planItemId(), planId).orElseThrow(() -> BizException.notFound("培训计划项"));
            if (p.getStatus() != TrainingPlanStatus.APPROVED) {
                throw new BizException(p.getPlanYear() + " 年的培训计划" + p.getStatus().getLabel() + "，批准后才能按计划登记培训");
            }
            if (item.getKind() != req.kind()) {
                throw new BizException("计划里这一项是" + item.getKind().getLabel() + "，和选的培训类型不一致");
            }
            if (req.trainedOn().getYear() != p.getPlanYear()) {
                throw new BizException("培训日期不在 " + p.getPlanYear() + " 年内，不能对应这一年的计划");
            }
        }
        if (req.trainedOn().isAfter(time.today())) {
            throw new BizException("培训日期不能晚于今天");
        }
        if (req.trainedOn().getYear() < 2000) {
            throw new BizException("请核对培训日期");
        }
        boolean forPost = req.kind() == TrainingKind.ONBOARD || req.kind() == TrainingKind.TRANSFER;
        String post = forPost ? StaffService.blankToNull(req.targetPost()) : null;
        if (forPost && post == null) {
            throw new BizException(req.kind().getLabel() + "要填培训岗位，考核合格后才能上岗");
        }
        boolean assessed = req.attendees().stream().anyMatch(a -> a.passed() != null);
        if (forPost && req.attendees().stream().anyMatch(a -> a.passed() == null)) {
            throw new BizException(req.kind().getLabel() + "每个人都要有考核结果");
        }
        if (assessed && StaffService.blankToNull(req.assessMethod()) == null) {
            throw new BizException("有考核结果的，请填写考核方式（如笔试、现场提问、实操）");
        }
        Set<Long> ids = req.attendees().stream().map(AttendeeReq::staffId).collect(Collectors.toSet());
        if (ids.size() != req.attendees().size()) {
            throw new BizException("参加人员有重复");
        }
        Map<Long, StaffMember> people = staff.findAllById(ids).stream().collect(Collectors.toMap(StaffMember::getId, Function.identity()));
        for (Long id : ids) {
            StaffMember s = people.get(id);
            if (s == null) {
                throw BizException.notFound("从业人员");
            }
            if (s.getLeftOn() != null && req.trainedOn().isAfter(s.getLeftOn())) {
                throw new BizException(s.getName() + " 已于 " + s.getLeftOn() + " 离职，不能登记之后的培训");
            }
        }
        TrainingSession t = new TrainingSession();
        t.setSessionNo(docNo.next("PX", time.today()));
        t.setPlanItemId(item == null ? null : item.getId());
        t.setKind(req.kind());
        t.setCategory(req.category());
        t.setTopic(req.topic().trim());
        t.setContent(req.content().trim());
        t.setMethod(req.method());
        t.setTrainedOn(req.trainedOn());
        t.setHours(req.hours());
        t.setTrainer(req.trainer().trim());
        t.setAssessMethod(StaffService.blankToNull(req.assessMethod()));
        t.setTargetPost(post);
        t.setCreatedBy(currentUser.usernameOrSystem());
        t.setCreatedAt(time.now());
        sessions.save(t);
        List<TrainingAttendee> list = new ArrayList<>();
        for (AttendeeReq a : req.attendees()) {
            StaffMember s = people.get(a.staffId());
            TrainingAttendee x = new TrainingAttendee();
            x.setSessionId(t.getId());
            x.setStaffId(s.getId());
            x.setStaffName(s.getName());
            x.setPostName(s.getPostName());
            x.setPassed(a.passed());
            x.setScore(StaffService.blankToNull(a.score()));
            list.add(x);
        }
        attendees.saveAll(list);
        long failed = list.stream().filter(a -> Boolean.FALSE.equals(a.getPassed())).count();
        audit.log("登记培训", t.getSessionNo(), t.getKind().getLabel() + "“" + t.getTopic() + "”，" + t.getTrainedOn() + "，" + t.getHours() + " 学时，"
                + list.size() + " 人" + (failed > 0 ? "，" + failed + " 人考核不合格" : ""));
        return sessionViews(List.of(t)).get(0);
    }

    @LocksFirst
    @Transactional
    public SessionView voidSession(Long id, ReasonReq req) {
        TrainingSession t = sessions.lockById(id).orElseThrow(() -> BizException.notFound("培训记录"));
        if (t.getVoidedAt() != null) {
            throw new BizException("培训记录 " + t.getSessionNo() + " 已作废");
        }
        t.setVoidReason(req.reason().trim());
        t.setVoidedBy(currentUser.usernameOrSystem());
        t.setVoidedAt(time.now());
        sessions.save(t);
        audit.log("作废培训记录", t.getSessionNo(), "“" + t.getTopic() + "”，" + t.getTrainedOn(), t.getVoidReason());
        return sessionViews(List.of(t)).get(0);
    }

    // ---------- 工具 ----------

    private TrainingPlan lockPlan(Long id) {
        return plans.lockById(id).orElseThrow(() -> BizException.notFound("培训计划"));
    }

    private TrainingPlan lockDraft(Long id) {
        TrainingPlan p = lockPlan(id);
        if (p.getStatus() != TrainingPlanStatus.DRAFT) {
            throw new BizException("计划当前为" + p.getStatus().getLabel() + "，不能修改" + (p.getStatus() == TrainingPlanStatus.APPROVED ? "，请先“调整计划”" : ""));
        }
        return p;
    }

    private TrainingPlan lockSubmitted(Long id) {
        TrainingPlan p = lockPlan(id);
        if (p.getStatus() != TrainingPlanStatus.SUBMITTED) {
            throw new BizException("计划当前为" + p.getStatus().getLabel() + "，没有待批准的内容");
        }
        return p;
    }

    private static String ref(TrainingPlan p) {
        return "training_plan#" + p.getPlanYear() + " 第 " + p.getVersionNo() + " 版";
    }

    private static String describe(TrainingPlanItem i) {
        return i.getKind().getLabel() + "“" + i.getTopic() + "”，" + i.getCategory().getLabel() + "，对象 " + i.getAudience() + "，" + i.getHours() + " 学时"
                + (i.getDueOn() == null ? "" : "，" + i.getDueOn() + " 前");
    }

    private static String cut(String s) {
        return s.length() <= 490 ? s : s.substring(0, 490);
    }

    private PlanView view(TrainingPlan p) {
        return planViews(List.of(p)).get(0);
    }

    private List<PlanView> planViews(List<TrainingPlan> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        LocalDate today = time.today();
        List<TrainingPlanItem> all = items.findByPlanIdInOrderById(list.stream().map(TrainingPlan::getId).toList());
        Set<Long> done = all.isEmpty() ? Set.of() : Set.copyOf(sessions.findDoneItemIds(all.stream().map(TrainingPlanItem::getId).toList(), today));
        Map<Long, List<TrainingPlanItem>> byPlan = all.stream().collect(Collectors.groupingBy(TrainingPlanItem::getPlanId));
        return list.stream().map(p -> {
            List<TrainingPlanItem> mine = byPlan.getOrDefault(p.getId(), List.of());
            List<String> gaps = new ArrayList<>();
            for (TrainingKind k : List.of(TrainingKind.ONBOARD, TrainingKind.ANNUAL)) {
                if (mine.stream().noneMatch(i -> i.getKind() == k)) {
                    gaps.add(k.getLabel());
                }
            }
            for (TrainingCategory c : TrainingCategory.values()) {
                if (mine.stream().noneMatch(i -> i.getCategory() == c)) {
                    gaps.add(c.getLabel());
                }
            }
            return new PlanView(p.getId(), p.getPlanYear(), p.getVersionNo(), p.getStatus(), p.getStatus().getLabel(), p.getNote(), p.getCreatedBy(),
                    p.getSubmittedBy(), p.getSubmittedAt(), p.getApprovedBy(), p.getApprovedAt(),
                    mine.stream().map(i -> new ItemView(i.getId(), i.getKind(), i.getKind().getLabel(), i.getCategory(), i.getCategory().getLabel(), i.getTopic(),
                            i.getAudience(), i.getDueOn(), i.getHours(), done.contains(i.getId()),
                            i.getDueOn() != null && i.getDueOn().isBefore(today) && !done.contains(i.getId()))).toList(), gaps);
        }).toList();
    }

    private List<SessionView> sessionViews(List<TrainingSession> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<AttendeeView>> people = new HashMap<>();
        attendees.findBySessionIdInOrderById(list.stream().map(TrainingSession::getId).toList())
                .forEach(a -> people.computeIfAbsent(a.getSessionId(), k -> new ArrayList<>())
                        .add(new AttendeeView(a.getStaffId(), a.getStaffName(), a.getPostName(), a.getPassed(), a.getScore())));
        return list.stream().map(t -> new SessionView(t.getId(), t.getSessionNo(), t.getPlanItemId(), t.getKind(), t.getKind().getLabel(), t.getCategory(),
                t.getCategory().getLabel(), t.getTopic(), t.getContent(), t.getMethod(), t.getMethod().getLabel(), t.getTrainedOn(), t.getHours(), t.getTrainer(),
                t.getAssessMethod(), t.getTargetPost(), people.getOrDefault(t.getId(), List.of()), t.getCreatedBy(), t.getCreatedAt(), t.getVoidReason(),
                t.getVoidedBy(), t.getVoidedAt())).toList();
    }
}
