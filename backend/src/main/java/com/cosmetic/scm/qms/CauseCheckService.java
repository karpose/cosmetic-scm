package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.complaint.Complaint;
import com.cosmetic.scm.complaint.ComplaintChecks;
import com.cosmetic.scm.complaint.ComplaintRepository;
import com.cosmetic.scm.domain.CapaSource;
import com.cosmetic.scm.domain.CapaStatus;
import com.cosmetic.scm.domain.CapaType;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.CauseCheckAspect;
import com.cosmetic.scm.domain.CauseCheckStatus;
import com.cosmetic.scm.domain.CauseCheckTrigger;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.ItemRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 有因启动自查（主体责任规定第十九条；《化妆品不良反应监测管理办法》第二十六条）：抽检不合格、严重或可能引发较大社会影响的不良反应等，
 * 先采取风险控制措施，按方案自查，形成报告（启动原因、发现的问题、质量安全评价、整改措施），QSO 批准后报告法定代表人、反馈部门；
 * 因不良反应启动的还要按期报送监测机构和药监部门。整改完成、评估风险消除后才解除控制。系统不自动冻结、不自动召回。
 * 写操作先锁自查行；从投诉发起或关联的先锁投诉（顺序 投诉 → 自查）。规则见 docs/PLM-默认规则.md 的“有因启动自查”。
 */
@Service
@RequiredArgsConstructor
public class CauseCheckService {

    private static final Set<CauseCheckStatus> RUNNING = EnumSet.of(CauseCheckStatus.OPEN, CauseCheckStatus.SUBMITTED, CauseCheckStatus.APPROVED);

    private final CauseCheckRepository checks;
    private final ComplaintRepository complaints;
    private final CapaRepository capas;
    private final DeviationService deviations;
    private final LegalRepRepository legalReps;
    private final ItemRepository items;
    private final BatchRepository batches;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    /** happenedOn：获知日期。从投诉发起的按投诉的受理日期和产品。controls：已经采取的风险控制措施。 */
    public record CreateReq(@NotNull(message = "请选择启动原因") CauseCheckTrigger cause, @NotNull(message = "请选择获知日期") LocalDate happenedOn,
                            @Size(max = 100, message = "报告或文书编号最多 100 字") String causeRef,
                            @NotBlank(message = "请写明启动自查的原因") @Size(max = 1000, message = "原因最多 1000 字") String reason, Long itemId,
                            @Size(max = 40) String batchNo,
                            @NotBlank(message = "请写明已采取的风险控制措施") @Size(max = 1000, message = "风险控制措施最多 1000 字") String controls) {
    }

    public record FromComplaintReq(@NotBlank(message = "请写明启动自查的原因") @Size(max = 1000, message = "原因最多 1000 字") String reason,
                                   @NotBlank(message = "请写明已采取的风险控制措施") @Size(max = 1000, message = "风险控制措施最多 1000 字") String controls) {
    }

    /** 自查方案和报告内容，自查中可以反复保存。 */
    public record ContentReq(@NotBlank(message = "请写明已采取的风险控制措施") @Size(max = 1000, message = "风险控制措施最多 1000 字") String controls,
                             @Size(max = 2000, message = "自查方案最多 2000 字") String plan, Set<CauseCheckAspect> aspects,
                             @Size(max = 2000, message = "发现的问题最多 2000 字") String problems,
                             @Size(max = 2000, message = "质量安全评价最多 2000 字") String assessment,
                             @Size(max = 2000, message = "整改措施最多 2000 字") String measures) {
    }

    public record CapaReq(@NotNull(message = "请选择纠正还是预防") CapaType actionType, @NotBlank(message = "请填写措施内容") @Size(max = 900, message = "措施内容最多 900 字") String description,
                          @NotBlank(message = "请填写负责人") @Size(max = 64) String owner, @NotNull(message = "请选择完成期限") LocalDate dueDate) {
    }

    public record LinkReq(@NotEmpty(message = "请选择投诉") List<Long> complaintIds) {
    }

    public record SignReq(@NotBlank(message = "请输入签批密码") String password) {
    }

    public record NoteReq(@NotBlank(message = "请写明原因") @Size(max = 300, message = "原因最多 300 字") String note) {
    }

    public record RepReq(@NotNull(message = "请选择报告日期") LocalDate reportedOn,
                         @NotBlank(message = "请写明反馈了哪些部门") @Size(max = 500, message = "反馈情况最多 500 字") String feedback) {
    }

    public record AuthorityReq(@NotNull(message = "请选择报送日期") LocalDate reportedOn,
                               @NotBlank(message = "请填写报送的监测机构和药监部门") @Size(max = 200, message = "报送机构最多 200 字") String authority,
                               @Size(max = 100, message = "回执编号最多 100 字") String ref) {
    }

    public record CloseReq(@NotBlank(message = "请写明对质量管理体系的评估，确认风险因素已消除") @Size(max = 1000, message = "体系评估最多 1000 字") String systemAssessment,
                           @NotBlank(message = "请输入签批密码") String password) {
    }

    public record LinkedComplaint(Long id, String complaintNo, LocalDate receivedDate, String severityLabel, String statusLabel) {
    }

    public record LinkedCapa(Long id, String capaNo, String description, String owner, LocalDate dueDate, String statusLabel, boolean verified) {
    }

    /** authorityDue：关联的不良反应里最早的报送截止日，不要求报送的为空；authorityLate：没报送且过期，或报送得晚了。 */
    public record CheckView(Long id, String checkNo, CauseCheckTrigger cause, String causeLabel, LocalDate happenedOn, String causeRef, String reason,
                            Long itemId, String itemName, Long batchId, String batchNo, String controls, String plan, List<CauseCheckAspect> aspects,
                            String aspectLabels, String problems, String assessment, String measures, CauseCheckStatus status, String statusLabel,
                            String createdBy, LocalDateTime createdAt, String submittedBy, LocalDateTime submittedAt, String rejectNote, String approvedBy,
                            LocalDateTime approvedAt, LocalDate repReportedOn, String repName, String feedback, LocalDate authorityOn, String authority,
                            String authorityRef, LocalDate authorityDue, boolean authorityLate, String systemAssessment, String closedBy,
                            LocalDateTime closedAt, String cancelReason, String cancelledBy, LocalDateTime cancelledAt, List<LinkedComplaint> complaints,
                            List<LinkedCapa> capas) {
    }

    @Transactional(readOnly = true)
    public List<CheckView> list() {
        return views(checks.findTop300ByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public CheckView get(Long id) {
        return view(checks.findById(id).orElseThrow(() -> BizException.notFound("有因启动自查")));
    }

    /** 还没结束的，总览待办用。 */
    @Transactional(readOnly = true)
    public List<CheckView> running() {
        return views(checks.findByStatusInOrderById(RUNNING));
    }

    @Transactional(readOnly = true)
    public List<CheckView> exportRows(LocalDate from, LocalDate to) {
        return views(checks.findByHappenedOnBetweenOrderByIdDesc(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to));
    }

    /** 先取单号，锁住流水行。因不良反应启动的要从投诉发起，这样期限和关闭条件才对得上。 */
    @LocksFirst
    @Transactional
    public CheckView create(CreateReq req) {
        String no = docNo.next("YY", time.today());
        if (req.cause() == CauseCheckTrigger.ADVERSE) {
            throw new BizException("因不良反应启动的，请在“投诉”里找到那条不良反应，点“启动自查”");
        }
        if (req.happenedOn().isAfter(time.today())) {
            throw new BizException("获知日期不能晚于今天");
        }
        Batch batch = req.batchNo() == null || req.batchNo().isBlank() ? null
                : batches.findByBatchNo(req.batchNo().trim()).orElseThrow(() -> new BizException("批号 " + req.batchNo().trim() + " 不存在"));
        Item item = req.itemId() == null ? null : items.findById(req.itemId()).orElseThrow(() -> BizException.notFound("物料"));
        if (batch != null && item != null && !batch.getItemId().equals(item.getId())) {
            throw new BizException("批号 " + batch.getBatchNo() + " 不是 " + item.getName() + " 的批次");
        }
        CauseCheck k = open(no, req.cause(), req.happenedOn(), req.reason(), req.controls());
        k.setCauseRef(blankToNull(req.causeRef()));
        k.setItemId(item != null ? item.getId() : batch == null ? null : batch.getItemId());
        k.setBatchId(batch == null ? null : batch.getId());
        checks.save(k);
        logStart(k);
        return view(k);
    }

    @LocksFirst
    @Transactional
    public CheckView createFromComplaint(Long complaintId, FromComplaintReq req) {
        Complaint c = lockAdverse(complaintId);
        requireUnlinked(c);
        CauseCheck k = open(docNo.next("YY", time.today()), CauseCheckTrigger.ADVERSE, c.getReceivedDate(), req.reason(), req.controls());
        k.setCauseRef(c.getComplaintNo());
        k.setItemId(c.getItemId());
        k.setBatchId(c.getBatchId());
        checks.save(k);
        c.setCauseCheckId(k.getId());
        complaints.save(c);
        logStart(k);
        return view(k);
    }

    /** 同一产品的多件不良反应可以并进一次自查。先按 id 顺序锁投诉，再锁自查。 */
    @LocksFirst
    @Transactional
    public CheckView link(Long id, LinkReq req) {
        List<Complaint> list = req.complaintIds().stream().filter(Objects::nonNull).distinct().sorted().map(this::lockAdverse).toList();
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.OPEN, "关联投诉");
        if (k.getItemId() == null) {
            throw new BizException("这次自查没有登记产品，不能关联投诉");
        }
        for (Complaint c : list) {
            requireUnlinked(c);
            if (!c.getItemId().equals(k.getItemId())) {
                throw new BizException("投诉 " + c.getComplaintNo() + " 的产品和这次自查的不一样");
            }
            c.setCauseCheckId(k.getId());
            complaints.save(c);
            audit.log("有因启动自查关联投诉", k.getCheckNo(), c.getComplaintNo());
        }
        return view(k);
    }

    @LocksFirst
    @Transactional
    public CheckView save(Long id, ContentReq req) {
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.OPEN, "修改");
        k.setControls(req.controls().trim());
        k.setPlan(blankToNull(req.plan()));
        Set<CauseCheckAspect> aspects = req.aspects() == null ? Set.of() : req.aspects();
        k.setAspects(aspects.isEmpty() ? null : aspects.stream().sorted().map(Enum::name).collect(Collectors.joining(",")));
        k.setProblems(blankToNull(req.problems()));
        k.setAssessment(blankToNull(req.assessment()));
        k.setMeasures(blankToNull(req.measures()));
        checks.save(k);
        audit.log("保存有因启动自查", k.getCheckNo(), "控制措施：" + k.getControls() + (k.getProblems() == null ? "" : "；发现的问题：" + k.getProblems()));
        return view(k);
    }

    /** 整改措施转 CAPA。自查中和批准后整改阶段都能加。 */
    @LocksFirst
    @Transactional
    public CheckView createCapa(Long id, CapaReq req) {
        CauseCheck k = lock(id);
        if (k.getStatus() != CauseCheckStatus.OPEN && k.getStatus() != CauseCheckStatus.APPROVED) {
            throw new BizException("自查 " + k.getCheckNo() + " 当前为" + k.getStatus().getLabel() + "，不能转 CAPA");
        }
        if (req.dueDate().isBefore(time.today())) {
            throw new BizException("完成期限不能早于今天");
        }
        DeviationService.CapaView capa = deviations.createCapa(new DeviationService.CapaReq(CapaSource.CAUSE_CHECK, k.getCheckNo(), null, req.actionType(),
                "有因启动自查整改：" + req.description().trim(), req.owner(), req.dueDate()));
        audit.log("有因启动自查转 CAPA", k.getCheckNo(), "CAPA " + capa.capaNo());
        return view(k);
    }

    @LocksFirst
    @Transactional
    public CheckView submit(Long id) {
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.OPEN, "提交");
        StringBuilder missing = new StringBuilder();
        append(missing, k.getPlan(), "自查方案");
        append(missing, k.getAspects(), "自查的方面");
        append(missing, k.getProblems(), "发现的问题");
        append(missing, k.getAssessment(), "产品质量安全评价");
        append(missing, k.getMeasures(), "整改措施");
        if (!missing.isEmpty()) {
            throw new BizException("自查报告还缺" + missing + "，填好保存后再提交");
        }
        k.setStatus(CauseCheckStatus.SUBMITTED);
        k.setSubmittedBy(currentUser.usernameOrSystem());
        k.setSubmittedAt(time.now());
        k.setRejectNote(null);
        checks.save(k);
        audit.log("提交有因启动自查报告", k.getCheckNo(), "质量安全评价：" + k.getAssessment(), k.getMeasures());
        return view(k);
    }

    @LocksFirst
    @Transactional
    public CheckView approve(Long id, SignReq req) {
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.SUBMITTED, "批准");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(k.getSubmittedBy())) {
            throw new BizException("批准人不能是提交人");
        }
        k.setStatus(CauseCheckStatus.APPROVED);
        k.setApprovedBy(signer.getUsername());
        k.setApprovedAt(time.now());
        checks.save(k);
        audit.log("批准有因启动自查报告", k.getCheckNo(), "签批人 " + signer.getDisplayName());
        return view(k);
    }

    @LocksFirst
    @Transactional
    public CheckView reject(Long id, NoteReq req) {
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.SUBMITTED, "退回");
        k.setStatus(CauseCheckStatus.OPEN);
        k.setRejectNote(req.note().trim());
        checks.save(k);
        audit.log("退回有因启动自查报告", k.getCheckNo(), "退回重新自查", k.getRejectNote());
        return view(k);
    }

    /** 登记向法定代表人报告、向部门反馈。报告人写那天在任的法定代表人。 */
    @LocksFirst
    @Transactional
    public CheckView reportToRep(Long id, RepReq req) {
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.APPROVED, "登记向法定代表人报告");
        if (k.getRepReportedOn() != null) {
            throw new BizException("已登记 " + k.getRepReportedOn() + " 向" + k.getRepName() + "报告");
        }
        requireAfterApproval(k, req.reportedOn(), "报告日期");
        LocalDate day = req.reportedOn();
        LegalRep rep = legalReps.findAllByOrderByIdDesc().stream()
                .filter(p -> !day.isBefore(p.getAppointedOn()) && (p.getEndedOn() == null || !day.isAfter(p.getEndedOn()))).findFirst()
                .orElseThrow(() -> new BizException(day + " 没有在任的法定代表人，请先在“组织机构”里登记"));
        k.setRepReportedOn(day);
        k.setRepName(rep.getPersonName());
        k.setFeedback(req.feedback().trim());
        k.setRepRecordedBy(currentUser.usernameOrSystem());
        checks.save(k);
        audit.log("有因启动自查报告法定代表人", k.getCheckNo(), day + " 向" + rep.getTitle().getLabel() + " " + rep.getPersonName() + " 报告", k.getFeedback());
        return view(k);
    }

    /** 登记把自查报告报送给省级监测机构和药监部门。 */
    @LocksFirst
    @Transactional
    public CheckView reportToAuthority(Long id, AuthorityReq req) {
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.APPROVED, "登记报送");
        if (k.getAuthorityOn() != null) {
            throw new BizException("已登记 " + k.getAuthorityOn() + " 报送");
        }
        requireAfterApproval(k, req.reportedOn(), "报送日期");
        k.setAuthorityOn(req.reportedOn());
        k.setAuthority(req.authority().trim());
        k.setAuthorityRef(blankToNull(req.ref()));
        k.setAuthorityBy(currentUser.usernameOrSystem());
        checks.save(k);
        audit.log("报送有因启动自查报告", k.getCheckNo(), k.getAuthorityOn() + " 报送" + k.getAuthority() + (k.getAuthorityRef() == null ? "" : "，回执 " + k.getAuthorityRef()));
        return view(k);
    }

    /** 整改完成、评估风险因素消除后解除控制（第十九条第三款）。 */
    @LocksFirst
    @Transactional
    public CheckView close(Long id, CloseReq req) {
        CauseCheck k = lock(id);
        requireStatus(k, CauseCheckStatus.APPROVED, "解除控制");
        AppUser signer = signature.verify(req.password());
        if (k.getRepReportedOn() == null) {
            throw new BizException("还没有登记向法定代表人报告，不能解除控制");
        }
        CheckView now = view(k);
        if (now.authorityDue() != null && k.getAuthorityOn() == null) {
            throw new BizException("自查报告还没有登记报送监测机构和药监部门，不能解除控制");
        }
        List<String> openCapas = now.capas().stream().filter(x -> !x.verified()).map(LinkedCapa::capaNo).toList();
        if (!openCapas.isEmpty()) {
            throw new BizException("CAPA " + String.join("、", openCapas) + " 还没有验证，不能解除控制");
        }
        k.setStatus(CauseCheckStatus.CLOSED);
        k.setSystemAssessment(req.systemAssessment().trim());
        k.setClosedBy(signer.getUsername());
        k.setClosedAt(time.now());
        checks.save(k);
        audit.log("有因启动自查解除控制", k.getCheckNo(), "签批人 " + signer.getDisplayName(), k.getSystemAssessment());
        return view(k);
    }

    /** 批准前可以作废。关联的投诉要重新启动自查。 */
    @LocksFirst
    @Transactional
    public CheckView cancel(Long id, NoteReq req) {
        CauseCheck k = lock(id);
        if (k.getStatus() != CauseCheckStatus.OPEN && k.getStatus() != CauseCheckStatus.SUBMITTED) {
            throw new BizException("自查 " + k.getCheckNo() + " 当前为" + k.getStatus().getLabel() + "，不能作废");
        }
        k.setStatus(CauseCheckStatus.CANCELLED);
        k.setCancelReason(req.note().trim());
        k.setCancelledBy(currentUser.usernameOrSystem());
        k.setCancelledAt(time.now());
        checks.save(k);
        audit.log("作废有因启动自查", k.getCheckNo(), "已登记的内容和 CAPA 保留", k.getCancelReason());
        return view(k);
    }

    private CauseCheck open(String no, CauseCheckTrigger cause, LocalDate happenedOn, String reason, String controls) {
        CauseCheck k = new CauseCheck();
        k.setCheckNo(no);
        k.setCause(cause);
        k.setHappenedOn(happenedOn);
        k.setReason(reason.trim());
        k.setControls(controls.trim());
        k.setStatus(CauseCheckStatus.OPEN);
        k.setCreatedBy(currentUser.usernameOrSystem());
        k.setCreatedAt(time.now());
        return k;
    }

    private void logStart(CauseCheck k) {
        audit.log("启动有因自查", k.getCheckNo(), k.getCause().getLabel() + (k.getCauseRef() == null ? "" : "，" + k.getCauseRef()) + "；控制措施：" + k.getControls(), k.getReason());
    }

    private Complaint lockAdverse(Long id) {
        Complaint c = complaints.lockById(id).orElseThrow(() -> BizException.notFound("投诉"));
        if (c.getCategory() != ComplaintCategory.ADVERSE) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 不是不良反应");
        }
        if (c.getStatus() != CaseStatus.OPEN) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 已关闭");
        }
        return c;
    }

    private void requireUnlinked(Complaint c) {
        if (c.getCauseCheckId() != null) {
            CauseCheck old = checks.findById(c.getCauseCheckId()).orElseThrow();
            if (old.getStatus() != CauseCheckStatus.CANCELLED) {
                throw new BizException("投诉 " + c.getComplaintNo() + " 已有自查 " + old.getCheckNo());
            }
        }
    }

    private CauseCheck lock(Long id) {
        return checks.lockById(id).orElseThrow(() -> BizException.notFound("有因启动自查"));
    }

    private static void requireStatus(CauseCheck k, CauseCheckStatus need, String action) {
        if (k.getStatus() != need) {
            throw new BizException("自查 " + k.getCheckNo() + " 当前为" + k.getStatus().getLabel() + "，不能" + action);
        }
    }

    private void requireAfterApproval(CauseCheck k, LocalDate day, String label) {
        if (day.isAfter(time.today()) || day.isBefore(k.getApprovedAt().toLocalDate())) {
            throw new BizException(label + "应在批准日期 " + k.getApprovedAt().toLocalDate() + " 到今天之间");
        }
    }

    private CheckView view(CauseCheck k) {
        return views(List.of(k)).get(0);
    }

    private List<CheckView> views(List<CauseCheck> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Complaint>> linked = complaints.findByCauseCheckIdIn(list.stream().map(CauseCheck::getId).toList()).stream()
                .collect(Collectors.groupingBy(Complaint::getCauseCheckId));
        Map<String, List<Capa>> capaMap = capas.findBySourceTypeAndSourceNoInOrderById(CapaSource.CAUSE_CHECK, list.stream().map(CauseCheck::getCheckNo).toList())
                .stream().collect(Collectors.groupingBy(Capa::getSourceNo));
        Map<Long, Item> im = items.findAllById(ids(list, CauseCheck::getItemId)).stream().collect(Collectors.toMap(Item::getId, Function.identity()));
        Map<Long, Batch> bm = batches.findAllById(ids(list, CauseCheck::getBatchId)).stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        LocalDate today = time.today();
        return list.stream().map(k -> {
            List<Complaint> cs = linked.getOrDefault(k.getId(), List.of()).stream().sorted(Comparator.comparing(Complaint::getId)).toList();
            LocalDate due = cs.stream().map(ComplaintChecks::analysisDeadline).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            boolean late = due != null && k.getStatus() != CauseCheckStatus.CANCELLED && (k.getAuthorityOn() == null ? today : k.getAuthorityOn()).isAfter(due);
            List<CauseCheckAspect> aspects = k.getAspects() == null ? List.of() : Arrays.stream(k.getAspects().split(",")).map(CauseCheckAspect::valueOf).toList();
            Item item = k.getItemId() == null ? null : im.get(k.getItemId());
            Batch batch = k.getBatchId() == null ? null : bm.get(k.getBatchId());
            return new CheckView(k.getId(), k.getCheckNo(), k.getCause(), k.getCause().getLabel(), k.getHappenedOn(), k.getCauseRef(), k.getReason(),
                    k.getItemId(), item == null ? null : item.getName(), k.getBatchId(), batch == null ? null : batch.getBatchNo(), k.getControls(), k.getPlan(),
                    aspects, aspects.stream().map(CauseCheckAspect::getLabel).collect(Collectors.joining("、")), k.getProblems(), k.getAssessment(),
                    k.getMeasures(), k.getStatus(), k.getStatus().getLabel(), k.getCreatedBy(), k.getCreatedAt(), k.getSubmittedBy(), k.getSubmittedAt(),
                    k.getRejectNote(), k.getApprovedBy(), k.getApprovedAt(), k.getRepReportedOn(), k.getRepName(), k.getFeedback(), k.getAuthorityOn(),
                    k.getAuthority(), k.getAuthorityRef(), due, late, k.getSystemAssessment(), k.getClosedBy(), k.getClosedAt(), k.getCancelReason(),
                    k.getCancelledBy(), k.getCancelledAt(),
                    cs.stream().map(c -> new LinkedComplaint(c.getId(), c.getComplaintNo(), c.getReceivedDate(), c.getSeverity().getLabel(), c.getStatus().getLabel())).toList(),
                    capaMap.getOrDefault(k.getCheckNo(), List.of()).stream().map(x -> new LinkedCapa(x.getId(), x.getCapaNo(), x.getDescription(), x.getOwner(),
                            x.getDueDate(), x.getStatus().getLabel(), x.getStatus() == CapaStatus.VERIFIED)).toList());
        }).toList();
    }

    private static List<Long> ids(List<CauseCheck> list, Function<CauseCheck, Long> f) {
        return list.stream().map(f).filter(Objects::nonNull).distinct().toList();
    }

    private static void append(StringBuilder sb, String value, String label) {
        if (value == null || value.isBlank()) {
            sb.append(sb.isEmpty() ? "" : "、").append(label);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
