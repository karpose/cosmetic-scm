package com.cosmetic.scm.complaint;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.CauseCheckStatus;
import com.cosmetic.scm.domain.CauseRelation;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.Severity;
import com.cosmetic.scm.domain.rules.AdverseReportRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.InventoryService;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.qms.CauseCheck;
import com.cosmetic.scm.qms.CauseCheckRepository;
import com.cosmetic.scm.recall.Recall;
import com.cosmetic.scm.recall.RecallRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.Capability;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 投诉登记与处理：登记 → 指定处理人 → 调查 → 质量部门评价 → 签批关闭（GMP 第六十一条，检查要点第 22 项）。
 * 不良反应类按《化妆品不良反应监测管理办法》计算上报时限（{@link AdverseReportRule}），关闭前要登记上报、补齐监测记录；
 * 严重和可能引发较大社会影响的还要有已批准、已报送的有因启动自查。写操作先锁投诉行（事务第一句）。
 */
@Service
@RequiredArgsConstructor
public class ComplaintService {

    private final ComplaintRepository complaints;
    private final RecallRepository recalls;
    private final VigilanceStaffRepository staff;
    private final CauseCheckRepository causeChecks;
    private final BatchRepository batches;
    private final InventoryService inventory;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record ComplaintReq(@NotNull(message = "请选择受理日期") LocalDate receivedDate,
                               @NotBlank(message = "请填写来源渠道") @Size(max = 40) String channel,
                               Long customerId,
                               @Size(max = 100) String consumer,
                               @NotNull(message = "请选择产品") Long itemId,
                               @Size(max = 40) String batchNo,
                               @NotNull ComplaintCategory category,
                               @NotNull Severity severity,
                               @NotBlank(message = "请填写投诉内容") @Size(max = 1000) String description,
                               @Valid AdverseReq adverse) {

        public ComplaintReq(LocalDate receivedDate, String channel, Long customerId, String consumer, Long itemId, String batchNo,
                            ComplaintCategory category, Severity severity, String description) {
            this(receivedDate, channel, customerId, consumer, itemId, batchNo, category, severity, description, null);
        }
    }

    /** 不良反应监测记录。登记时知道多少填多少，关闭前要补齐前四项。 */
    public record AdverseReq(@Size(max = 100, message = "报告者信息最多 100 字") String consumer,
                             @Size(max = 100, message = "发生不良反应者信息最多 100 字") String affectedPerson,
                             @Size(max = 500, message = "症状或者体征最多 500 字") String symptoms, LocalDate occurredOn, LocalDate usedFrom,
                             LocalDate usedTo, @Size(max = 500, message = "诊疗情况最多 500 字") String medical) {
    }

    public record AssignReq(@NotBlank(message = "请选择处理人") @Size(max = 64) String username) {
    }

    public record ClassifyReq(@NotNull(message = "请选择类别") ComplaintCategory category, @NotNull(message = "请选择严重程度") Severity severity,
                              @NotBlank(message = "请写明调整原因") @Size(max = 300, message = "调整原因最多 300 字") String reason) {
    }

    public record InvestigateReq(@NotBlank(message = "请写明调查情况和可能的原因") @Size(max = 2000, message = "调查情况最多 2000 字") String investigation) {
    }

    /** measures：纠正预防措施、后续风险控制措施，和产品质量有关或可能有关的必填。 */
    public record EvaluateReq(@NotNull(message = "请判断和产品质量的关系") CauseRelation relation,
                              @NotBlank(message = "请写明分析评价意见") @Size(max = 1000, message = "分析评价意见最多 1000 字") String evaluation,
                              @Size(max = 1000, message = "措施最多 1000 字") String measures) {
    }

    public record ReportReq(@NotBlank(message = "请填写监测报告编号") @Size(max = 60) String reportNo,
                            @NotNull(message = "请选择上报日期") LocalDate reportedDate) {
    }

    public record CloseReq(@NotBlank(message = "请填写调查结论") @Size(max = 1000) String conclusion,
                           @Size(max = 1000) String capa,
                           @NotBlank(message = "请输入签批密码") String password) {
    }

    public record VoidReq(@NotBlank(message = "请填写作废原因") @Size(max = 300) String reason,
                          @NotBlank(message = "请输入签批密码") String password) {
    }

    /** reportState: NONE（非不良反应）/ DONE / PENDING / OVERDUE */
    public record ComplaintView(Long id, String complaintNo, LocalDate receivedDate, String channel, Long customerId,
                                String customerName, String consumer, Long itemId, String itemName, Long batchId,
                                String batchNo, ComplaintCategory category, String categoryLabel, Severity severity,
                                String severityLabel, String description, CaseStatus status, String statusLabel,
                                String reportState, LocalDate reportDeadline, Long reportDaysLeft, String reportNo,
                                LocalDate reportedDate, String conclusion, String capa, Long recallId, String recallNo,
                                String closedBy, LocalDateTime closedAt, String createdBy, LocalDateTime createdAt,
                                ComplaintChecks.Stage stage, String stageLabel, boolean needsEvaluation, String handler, String handlerName,
                                String investigation, String investigatedBy, LocalDateTime investigatedAt, CauseRelation relation,
                                String relationLabel, String evaluation, String evaluatedBy, LocalDateTime evaluatedAt,
                                boolean personVisible, String affectedPerson, String symptoms, LocalDate occurredOn, LocalDate usedFrom,
                                LocalDate usedTo, String medical, String filingNo, List<String> missingRecord, boolean needsCauseCheck,
                                LocalDate analysisDeadline, Long causeCheckId, String causeCheckNo, String causeCheckStatusLabel,
                                LocalDate analysisReportedOn, String voidReason, String voidedBy, LocalDateTime voidedAt) {
    }

    @Transactional(readOnly = true)
    public List<ComplaintView> list() {
        return toViews(complaints.findAllByOrderByIdDesc());
    }

    /** 不良反应监测记录导出，按获知（受理）日期过滤。 */
    @Transactional(readOnly = true)
    public List<ComplaintView> adverseRows(LocalDate from, LocalDate to) {
        return toViews(complaints.findByReceivedDateBetween(from == null ? LocalDate.of(1000, 1, 1) : from, to == null ? time.today() : to).stream()
                .filter(c -> c.getCategory() == ComplaintCategory.ADVERSE).sorted(java.util.Comparator.comparing(Complaint::getId).reversed()).toList());
    }

    /** 全部投诉，导出用。 */
    @Transactional(readOnly = true)
    public List<ComplaintView> listAll() {
        return toViews(complaints.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ComplaintView> open() {
        return toViews(complaints.findByStatus(CaseStatus.OPEN));
    }

    @Transactional
    public ComplaintView create(ComplaintReq req) {
        LocalDate today = time.today();
        if (req.receivedDate().isAfter(today)) {
            throw new BizException("受理日期不能晚于今天");
        }
        Item item = lookup.item(req.itemId());
        if (item.getItemType() != ItemType.FG) {
            throw new BizException("投诉针对成品，" + item.getName() + " 不是成品");
        }
        Long customerId = null;
        if (req.customerId() != null) {
            Partner c = lookup.partner(req.customerId());
            if (c.getKind() != PartnerKind.CUSTOMER) {
                throw new BizException(c.getName() + " 不是客户渠道");
            }
            customerId = c.getId();
        }
        Batch batch = null;
        if (req.batchNo() != null && !req.batchNo().isBlank()) {
            batch = inventory.batchByNo(req.batchNo());
            if (!batch.getItemId().equals(item.getId())) {
                throw new BizException("批号 " + batch.getBatchNo() + " 不是 " + item.getName() + " 的批次");
            }
        }
        Complaint c = new Complaint();
        c.setComplaintNo(docNo.next("CP", today));
        c.setReceivedDate(req.receivedDate());
        c.setChannel(req.channel().trim());
        c.setCustomerId(customerId);
        c.setConsumer(blankToNull(req.consumer()));
        c.setItemId(item.getId());
        c.setBatchId(batch == null ? null : batch.getId());
        c.setCategory(req.category());
        c.setSeverity(req.severity());
        c.setDescription(req.description().trim());
        c.setStatus(CaseStatus.OPEN);
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        if (req.adverse() != null && req.category() == ComplaintCategory.ADVERSE) {
            applyRecord(c, req.adverse());
        }
        complaints.save(c);
        audit.log("登记投诉", c.getComplaintNo(), item.getName() + (batch == null ? "" : " " + batch.getBatchNo()) + "，"
                + req.category().getLabel() + "（" + req.severity().getLabel() + "）", c.getDescription());
        return single(c);
    }

    /** 指定处理人：要是在任的投诉处理人员，不良反应要是监测人员。 */
    @LocksFirst
    @Transactional
    public ComplaintView assign(Long id, AssignReq req) {
        Complaint c = lockOpen(id);
        var duty = ComplaintChecks.dutyOf(c.getCategory());
        VigilanceStaff s = staff.findByEndedOnIsNullOrderById().stream()
                .filter(x -> x.getDuty() == duty && x.getUsername().equals(req.username())).findFirst()
                .orElseThrow(() -> new BizException(req.username() + " 不是在任的" + duty.getLabel() + "人员，请先在“处理和监测人员”里指定"));
        if (c.getInvestigatedAt() != null) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 已提交调查，不能再换处理人");
        }
        c.setHandler(s.getUsername());
        complaints.save(c);
        audit.log("指定投诉处理人", c.getComplaintNo(), s.getPersonName() + "（" + s.getUsername() + "）");
        return single(c);
    }

    /** 调整类别或严重程度：接到新情况后可能升级。评价要重做；换了类别，处理人不再合适的重新指定。 */
    @LocksFirst
    @Transactional
    public ComplaintView classify(Long id, ClassifyReq req) {
        Complaint c = lockOpen(id);
        if (c.getCategory() == req.category() && c.getSeverity() == req.severity()) {
            throw new BizException("类别和严重程度都没有变");
        }
        if (c.getReportedDate() != null && req.category() != ComplaintCategory.ADVERSE) {
            throw new BizException("已登记监测上报，不能改成其他类别");
        }
        String before = c.getCategory().getLabel() + "（" + c.getSeverity().getLabel() + "）";
        c.setCategory(req.category());
        c.setSeverity(req.severity());
        c.setRelation(null);
        c.setEvaluation(null);
        c.setEvaluatedBy(null);
        c.setEvaluatedAt(null);
        if (c.getInvestigatedAt() == null && !ComplaintChecks.handlerOnDuty(c, staff.findByEndedOnIsNullOrderById())) {
            c.setHandler(null);
        }
        complaints.save(c);
        audit.log("调整投诉类别", c.getComplaintNo(), before + " → " + c.getCategory().getLabel() + "（" + c.getSeverity().getLabel() + "）", req.reason().trim());
        return single(c);
    }

    /** 补充不良反应监测记录。关闭以后也能补，V72 以前的记录靠它补齐。审计只写改了哪几项，不写个人信息。 */
    @LocksFirst
    @Transactional
    public ComplaintView saveRecord(Long id, AdverseReq req) {
        Complaint c = complaint(id);
        if (c.getCategory() != ComplaintCategory.ADVERSE) {
            throw new BizException("只有不良反应类投诉要填监测记录");
        }
        List<String> changed = applyRecord(c, req);
        if (changed.isEmpty()) {
            throw new BizException("监测记录没有变化");
        }
        complaints.save(c);
        audit.log("补充不良反应监测记录", c.getComplaintNo(), "修改了" + String.join("、", changed));
        return single(c);
    }

    /** 处理人提交调查情况。重新提交的，之前的评价作废。 */
    @LocksFirst
    @Transactional
    public ComplaintView investigate(Long id, InvestigateReq req) {
        Complaint c = lockOpen(id);
        if (!ComplaintChecks.handlerOnDuty(c, staff.findByEndedOnIsNullOrderById())) {
            throw new BizException("请先指定处理人");
        }
        String me = currentUser.usernameOrSystem();
        if (!me.equals(c.getHandler())) {
            throw new BizException("只有处理人 " + c.getHandler() + " 能提交调查情况");
        }
        c.setInvestigation(req.investigation().trim());
        c.setInvestigatedBy(me);
        c.setInvestigatedAt(time.now());
        c.setRelation(null);
        c.setEvaluation(null);
        c.setEvaluatedBy(null);
        c.setEvaluatedAt(null);
        complaints.save(c);
        audit.log("提交投诉调查", c.getComplaintNo(), c.getInvestigation());
        return single(c);
    }

    /** 质量部门分析评价，不能是调查人。 */
    @LocksFirst
    @Transactional
    public ComplaintView evaluate(Long id, EvaluateReq req) {
        Complaint c = lockOpen(id);
        if (c.getInvestigatedAt() == null) {
            throw new BizException("处理人还没有提交调查情况，不能评价");
        }
        String me = currentUser.usernameOrSystem();
        if (me.equals(c.getInvestigatedBy())) {
            throw new BizException("评价人不能是调查人");
        }
        String measures = blankToNull(req.measures());
        if (measures == null && (req.relation() == CauseRelation.RELATED || req.relation() == CauseRelation.POSSIBLE)) {
            throw new BizException("和产品质量有关或可能有关的，请写明采取的措施");
        }
        c.setRelation(req.relation());
        c.setEvaluation(req.evaluation().trim());
        c.setCapa(measures);
        c.setEvaluatedBy(me);
        c.setEvaluatedAt(time.now());
        complaints.save(c);
        audit.log("评价投诉", c.getComplaintNo(), "和产品质量" + req.relation().getLabel() + "：" + c.getEvaluation(), measures);
        return single(c);
    }

    @LocksFirst
    @Transactional
    public ComplaintView report(Long id, ReportReq req) {
        Complaint c = complaint(id);
        if (c.getCategory() != ComplaintCategory.ADVERSE) {
            throw new BizException("只有不良反应类投诉需要监测上报");
        }
        if (c.getStatus() != CaseStatus.OPEN) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 已关闭");
        }
        if (req.reportedDate().isBefore(c.getReceivedDate()) || req.reportedDate().isAfter(time.today())) {
            throw new BizException("上报日期应在受理日期 " + c.getReceivedDate() + " 到今天之间");
        }
        if (c.getReportDue() == null) {
            c.setReportDue(reportDeadline(c));
        }
        c.setReportNo(req.reportNo().trim());
        c.setReportedDate(req.reportedDate());
        complaints.save(c);
        audit.log("不良反应上报", c.getComplaintNo(), "报告编号 " + c.getReportNo() + "，上报日期 " + c.getReportedDate());
        return single(c);
    }

    @LocksFirst
    @Transactional
    public ComplaintView close(Long id, CloseReq req, AppUser signer) {
        Complaint c = complaint(id);
        if (c.getStatus() != CaseStatus.OPEN) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 已关闭");
        }
        if (c.getCategory() == ComplaintCategory.ADVERSE && c.getReportedDate() == null) {
            throw new BizException("不良反应须先登记监测上报，才能关闭投诉");
        }
        if (c.getInvestigatedAt() == null) {
            throw new BizException("处理人还没有提交调查情况，不能关闭");
        }
        if (ComplaintChecks.needsEvaluation(c.getCategory()) && c.getEvaluatedAt() == null) {
            throw new BizException("质量部门还没有评价，不能关闭");
        }
        List<String> missing = ComplaintChecks.missingRecord(c);
        if (!missing.isEmpty()) {
            throw new BizException("不良反应监测记录缺" + String.join("、", missing) + "，请先补充");
        }
        if (ComplaintChecks.needsCauseCheck(c)) {
            CauseCheck k = c.getCauseCheckId() == null ? null : causeChecks.findById(c.getCauseCheckId()).orElse(null);
            if (k == null || k.getStatus() != CauseCheckStatus.APPROVED && k.getStatus() != CauseCheckStatus.CLOSED) {
                throw new BizException(c.getSeverity().getLabel() + "的不良反应要先完成有因启动自查，自查报告批准后才能关闭");
            }
            if (k.getAuthorityOn() == null) {
                throw new BizException("自查报告 " + k.getCheckNo() + " 还没有登记报送监测机构和药监部门，不能关闭");
            }
        }
        c.setStatus(CaseStatus.CLOSED);
        c.setConclusion(req.conclusion().trim());
        if (blankToNull(req.capa()) != null) {
            c.setCapa(req.capa().trim());
        }
        c.setClosedBy(signer.getDisplayName());
        c.setClosedAt(time.now());
        complaints.save(c);
        audit.log("关闭投诉", c.getComplaintNo(), "签批人 " + signer.getDisplayName()
                + (c.getCapa() == null ? "" : "；CAPA：" + c.getCapa()), c.getConclusion());
        return single(c);
    }

    @LocksFirst
    @Transactional
    public ComplaintView voidComplaint(Long id, VoidReq req, AppUser signer) {
        Complaint c = complaint(id);
        if (c.getStatus() != CaseStatus.OPEN) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 当前为" + c.getStatus().getLabel() + "，不能作废");
        }
        if (c.getReportedDate() != null) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 已登记不良反应监测上报，不能作废");
        }
        if (c.getRecallId() != null) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 已关联召回，不能作废");
        }
        c.setStatus(CaseStatus.VOIDED);
        c.setVoidReason(req.reason().trim());
        c.setVoidedBy(signer.getDisplayName());
        c.setVoidedAt(time.now());
        complaints.save(c);
        audit.log("作废投诉", c.getComplaintNo(), "签批人 " + signer.getDisplayName(), c.getVoidReason());
        return single(c);
    }

    /** 不良反应上报截止日，已上报的按上报当时的严重程度；非不良反应返回 null。 */
    public static LocalDate reportDeadline(Complaint c) {
        if (c.getCategory() != ComplaintCategory.ADVERSE) {
            return null;
        }
        if (c.getReportDue() != null) {
            return c.getReportDue();
        }
        return AdverseReportRule.deadline(c.getReceivedDate(), c.getSeverity());
    }

    private Complaint complaint(Long id) {
        return complaints.lockById(id).orElseThrow(() -> BizException.notFound("投诉"));
    }

    private Complaint lockOpen(Long id) {
        Complaint c = complaint(id);
        if (c.getStatus() != CaseStatus.OPEN) {
            throw new BizException("投诉 " + c.getComplaintNo() + " 已关闭");
        }
        return c;
    }

    /** 写入监测记录，返回改了的项目。留空的不清掉原值。 */
    private List<String> applyRecord(Complaint c, AdverseReq r) {
        LocalDate today = time.today();
        LocalDate occurred = r.occurredOn() == null ? c.getOccurredOn() : r.occurredOn();
        LocalDate from = r.usedFrom() == null ? c.getUsedFrom() : r.usedFrom();
        LocalDate to = r.usedTo() == null ? c.getUsedTo() : r.usedTo();
        if (occurred != null && occurred.isAfter(c.getReceivedDate())) {
            throw new BizException("不良反应发生日期不能晚于受理日期 " + c.getReceivedDate());
        }
        if (from != null && from.isAfter(today) || to != null && to.isAfter(today)) {
            throw new BizException("开始使用和停用日期不能晚于今天");
        }
        if (from != null && to != null && to.isBefore(from)) {
            throw new BizException("停用日期不能早于开始使用日期");
        }
        if (from != null && occurred != null && occurred.isBefore(from)) {
            throw new BizException("不良反应发生日期不能早于开始使用日期");
        }
        List<String> changed = new ArrayList<>();
        set(changed, "报告者信息", c.getConsumer(), blankToNull(r.consumer()), c::setConsumer);
        set(changed, "发生不良反应者信息", c.getAffectedPerson(), blankToNull(r.affectedPerson()), c::setAffectedPerson);
        set(changed, "症状或者体征", c.getSymptoms(), blankToNull(r.symptoms()), c::setSymptoms);
        set(changed, "发生日期", c.getOccurredOn(), r.occurredOn(), c::setOccurredOn);
        set(changed, "开始使用日期", c.getUsedFrom(), r.usedFrom(), c::setUsedFrom);
        set(changed, "停用日期", c.getUsedTo(), r.usedTo(), c::setUsedTo);
        set(changed, "诊疗情况", c.getMedical(), blankToNull(r.medical()), c::setMedical);
        return changed;
    }

    private static <T> void set(List<String> changed, String label, T old, T now, Consumer<T> setter) {
        if (now != null && !now.equals(old)) {
            setter.accept(now);
            changed.add(label);
        }
    }

    private ComplaintView single(Complaint c) {
        return toViews(List.of(c)).get(0);
    }

    private List<ComplaintView> toViews(List<Complaint> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(Complaint::getBatchId)
                        .filter(java.util.Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, String> recallNos = recalls.findAllById(list.stream().map(Complaint::getRecallId)
                        .filter(java.util.Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(Recall::getId, Recall::getRecallNo));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        List<VigilanceStaff> everyone = staff.findAllByOrderByEndedOnAscIdDesc();
        List<VigilanceStaff> onDuty = everyone.stream().filter(s -> s.getEndedOn() == null).toList();
        Map<String, String> names = everyone.stream().collect(Collectors.toMap(VigilanceStaff::getUsername, VigilanceStaff::getPersonName, (x, y) -> x));
        Map<Long, CauseCheck> checks = causeChecks.findAllById(list.stream().map(Complaint::getCauseCheckId).filter(java.util.Objects::nonNull).distinct().toList())
                .stream().filter(k -> k.getStatus() != CauseCheckStatus.CANCELLED).collect(Collectors.toMap(CauseCheck::getId, Function.identity()));
        // 发生不良反应者的信息和诊疗情况是个人健康信息，只给登记和处理的岗位，以及这件投诉的处理人
        boolean allowed = Capability.VIEW_ADVERSE_PERSON.granted();
        String me = currentUser.usernameOrSystem();
        LocalDate today = time.today();
        return list.stream().map(c -> {
            Partner cu = c.getCustomerId() == null ? null : pm.get(c.getCustomerId());
            Batch b = c.getBatchId() == null ? null : bm.get(c.getBatchId());
            CauseCheck k = c.getCauseCheckId() == null ? null : checks.get(c.getCauseCheckId());
            ComplaintChecks.Stage stage = ComplaintChecks.stage(c, onDuty);
            boolean person = allowed || me.equals(c.getHandler());
            LocalDate deadline = reportDeadline(c);
            String state;
            Long daysLeft = null;
            if (deadline == null) {
                state = "NONE";
            } else if (c.getReportedDate() != null) {
                state = "DONE";
            } else {
                daysLeft = ChronoUnit.DAYS.between(today, deadline);
                state = daysLeft < 0 ? "OVERDUE" : "PENDING";
            }
            return new ComplaintView(c.getId(), c.getComplaintNo(), c.getReceivedDate(), c.getChannel(), c.getCustomerId(),
                    cu == null ? null : cu.getName(), c.getConsumer(), c.getItemId(), im.get(c.getItemId()).getName(),
                    c.getBatchId(), b == null ? null : b.getBatchNo(), c.getCategory(), c.getCategory().getLabel(),
                    c.getSeverity(), c.getSeverity().getLabel(), c.getDescription(), c.getStatus(),
                    c.getStatus().getLabel(), state, deadline, daysLeft, c.getReportNo(), c.getReportedDate(),
                    c.getConclusion(), c.getCapa(), c.getRecallId(), recallNos.get(c.getRecallId()), c.getClosedBy(),
                    c.getClosedAt(), c.getCreatedBy(), c.getCreatedAt(), stage, stage.getLabel(), ComplaintChecks.needsEvaluation(c.getCategory()),
                    c.getHandler(), names.getOrDefault(c.getHandler(), c.getHandler()), c.getInvestigation(), c.getInvestigatedBy(), c.getInvestigatedAt(),
                    c.getRelation(), c.getRelation() == null ? null : c.getRelation().getLabel(), c.getEvaluation(), c.getEvaluatedBy(), c.getEvaluatedAt(),
                    person, person ? c.getAffectedPerson() : null, c.getSymptoms(), c.getOccurredOn(), c.getUsedFrom(), c.getUsedTo(),
                    person ? c.getMedical() : null, im.get(c.getItemId()).getFilingNo(), ComplaintChecks.missingRecord(c),
                    ComplaintChecks.needsCauseCheck(c), ComplaintChecks.analysisDeadline(c), k == null ? null : k.getId(),
                    k == null ? null : k.getCheckNo(), k == null ? null : k.getStatus().getLabel(), k == null ? null : k.getAuthorityOn(),
                    c.getVoidReason(), c.getVoidedBy(), c.getVoidedAt());
        }).toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
