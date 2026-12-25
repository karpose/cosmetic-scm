package com.cosmetic.scm.qms;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.rules.FactoryTestRule;
import com.cosmetic.scm.domain.rules.LabelMakerRule;
import com.cosmetic.scm.domain.rules.OemQsoRule;
import com.cosmetic.scm.oemcontract.OemRoster;
import com.cosmetic.scm.oemqso.OemQsoRepository;
import com.cosmetic.scm.oemqso.OemQsoTerms;
import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.complaint.Complaint;
import com.cosmetic.scm.complaint.ComplaintRepository;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.ComplaintCategory;
import com.cosmetic.scm.domain.Decision;
import com.cosmetic.scm.domain.DocStatus;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.ItemType;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.QcStage;
import com.cosmetic.scm.domain.ReturnDisposition;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.SourceType;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.inventory.Stock;
import com.cosmetic.scm.inventory.StockRepository;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.plm.ControlledDoc;
import com.cosmetic.scm.plm.ControlledDocRepository;
import com.cosmetic.scm.plm.ProductFiling;
import com.cosmetic.scm.plm.ProductFilingRepository;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.production.MoOutput;
import com.cosmetic.scm.quality.QualityDecision;
import com.cosmetic.scm.quality.QualityDecisionRepository;
import com.cosmetic.scm.recall.RecallRepository;
import com.cosmetic.scm.salesreturn.ReturnRecords;
import com.cosmetic.scm.salesreturn.SalesReturn;
import com.cosmetic.scm.salesreturn.SalesReturnLine;
import com.cosmetic.scm.salesreturn.SalesReturnLineRepository;
import com.cosmetic.scm.salesreturn.SalesReturnRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.UserRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * GMP 自查的自动核对：系统里有数据的检查项目，按自查期间核对一遍，给出“没发现问题 / 要注意 / 仅供参考”和例子。
 * 只读，不替代人工判定：制度是否建立、是否执行到位仍由检查人判断。都是批量查询，不在循环里查库。
 */
@Service
@RequiredArgsConstructor
public class GmpEvidenceService {
    private final com.cosmetic.scm.oemportal.OemReportRepository oemReports;
    private final OemQsoRepository oemQsos;
    private final com.cosmetic.scm.oemqso.OemQsoOfflineRepository oemQsoOfflines;

    /** 每项最多列几个例子。 */
    static final int MAX_DETAILS = 10;

    /** 投诉超过多少天没关算久拖。 */
    static final int COMPLAINT_OPEN_DAYS = 30;

    private final MasterLookup lookup;
    private final MfgOrderRepository mfgOrders;
    private final SupplierAuditRepository audits;
    private final com.cosmetic.scm.attachment.AttachmentRepository attachments;
    private final UserRepository users;
    private final ControlledDocRepository docs;
    private final com.cosmetic.scm.plm.DocRevisionRepository revisions;
    private final QsoAppointmentRepository qsoAppointments;
    private final QsoDelegationRepository qsoDelegations;
    private final QsoDelegationReviewRepository qsoReviews;
    private final QsoReportService qsoReportService;
    private final DeptAssessmentService deptAssessments;
    private final GmpSelfCheckRepository selfCheckRepo;
    private final GmpSelfCheckItemRepository selfCheckItems;
    private final QsoEvaluationService qsoEvaluationService;
    private final com.cosmetic.scm.staff.StaffMemberRepository staffMembers;
    private final com.cosmetic.scm.staff.HealthCheckRepository healthChecks;
    private final com.cosmetic.scm.staff.TrainingAttendeeRepository trainingAttendees;
    private final com.cosmetic.scm.staff.TrainingPlanRepository trainingPlans;
    private final com.cosmetic.scm.staff.TrainingPlanItemRepository trainingItems;
    private final com.cosmetic.scm.staff.TrainingSessionRepository trainingSessions;
    private final QualityDecisionRepository decisions;
    private final BatchRepository batches;
    private final com.cosmetic.scm.inventory.GenealogyRepository genealogy;
    private final RetainSampleRepository retains;
    private final RetainSiteRepository retainSites;
    private final RetainObservationService retainObservations;
    private final OrgService org;
    private final com.cosmetic.scm.sales.SalesRecordService salesRecordService;
    private final StockRepository stocks;
    private final com.cosmetic.scm.storage.StockCheckFacts stockChecks;
    private final ComplaintRepository complaints;
    private final com.cosmetic.scm.complaint.VigilanceStaffRepository vigilanceStaff;
    private final CauseCheckRepository causeChecks;
    private final OrgDepartmentRepository departments;
    private final RecallRepository recalls;
    private final SalesReturnRepository returns;
    private final SalesReturnLineRepository returnLines;
    private final RecordChecks recordChecks;
    private final AuditRepository auditLogs;
    private final ProductFilingRepository filings;
    private final com.cosmetic.scm.plm.AnnualReportRepository annualReports;
    private final com.cosmetic.scm.plm.FilingReviewRepository filingReviews;
    private final com.cosmetic.scm.plm.ConsistencyChecks consistency;
    private final com.cosmetic.scm.plm.FilingFactoryRepository filingFactories;
    private final com.cosmetic.scm.oemcontract.OemContractRepository oemContracts;
    private final com.cosmetic.scm.oemcontract.OemContractProductRepository oemContractProducts;
    private final com.cosmetic.scm.master.BomRepository boms;
    private final com.cosmetic.scm.master.BomLineRepository bomLines;
    private final com.cosmetic.scm.oemsupervision.OemSupervisionRepository oemSupervisions;
    private final com.cosmetic.scm.oemsupervision.OemSupervisionFindingRepository oemFindings;
    private final com.cosmetic.scm.oemsupervision.OemChangeRepository oemChanges;
    private final CapaRepository capas;
    private final DeviationRepository deviationRepo;
    private final com.cosmetic.scm.storage.StorageAreaRepository storageAreas;
    private final com.cosmetic.scm.storage.EnvRecordRepository envRecords;
    private final com.cosmetic.scm.storage.EnvExcursionRepository envExcursions;
    private final com.cosmetic.scm.recall.RecallDrillRepository recallDrills;
    private final com.cosmetic.scm.recall.RecallReportRepository recallReports;
    private final com.cosmetic.scm.recall.RecallStopAckRepository recallStopAcks;
    private final com.cosmetic.scm.sales.SoAllocationRepository soAllocations;
    private final com.cosmetic.scm.plm.FormulaLineRepository formulaLines;
    private final com.cosmetic.scm.quality.QualitySpecRepository qualitySpecs;
    private final com.cosmetic.scm.oemsupply.OemSpecAckRepository oemSpecAcks;
    private final com.cosmetic.scm.oemsupply.OemResultAckRepository oemResultAcks;
    private final com.cosmetic.scm.production.MfgIssueRepository mfgIssues;
    private final com.cosmetic.scm.production.ConsignmentStock consignment;
    private final com.cosmetic.scm.approvedlist.ApprovedMaterialRepository approvedMaterials;
    private final com.cosmetic.scm.supplierfile.SupplierFiles supplierFiles;
    private final com.cosmetic.scm.keymaterial.KeyMaterialRepository keyMaterials;
    private final com.cosmetic.scm.supplierfile.SupplierChangeRepository supplierChanges;
    private final com.cosmetic.scm.purchase.PurchaseOrderRepository purchaseOrders;
    private final com.cosmetic.scm.transport.TransportReqRepository transportReqs;
    private final com.cosmetic.scm.transport.TransportRecordRepository transportRecords;
    private final com.cosmetic.scm.transport.TransportDocRepository transportDocs;
    private final TimeProvider time;

    @org.springframework.beans.factory.annotation.Value("${scm.return.disposition-overdue-days:30}")
    private int dispositionOverdueDays;

    /** 出库、完工后多少天内登记运输记录，和总览待办一致。 */
    @org.springframework.beans.factory.annotation.Value("${scm.transport.record-grace-days:3}")
    private int transportGraceDays;

    /** 召回演练的周期（月），和总览到期提醒一致。 */
    @org.springframework.beans.factory.annotation.Value("${scm.recall.drill-interval-months:12}")
    private int drillIntervalMonths;

    /** level：OK 没发现问题，WARN 要注意，INFO 仅供参考。 */
    public record Evidence(int itemNo, String level, String summary, List<String> details) {
    }

    /** orders：期间内新建、完工或现在还没完成的委托单（不含自产）。 */
    private record Ctx(LocalDate from, LocalDate to, LocalDateTime start, LocalDateTime end, LocalDate today, Map<Long, Item> items, Map<Long, Partner> partners,
                       List<MfgOrder> orders, List<QualityDecision> decisionsInPeriod) {

        boolean in(LocalDateTime t) {
            return t != null && !t.isBefore(start) && t.isBefore(end);
        }

        boolean in(LocalDate d) {
            return d != null && !d.isBefore(from) && !d.isAfter(to);
        }
    }

    @Transactional(readOnly = true)
    public List<Evidence> evidence(LocalDate from, LocalDate to) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        List<MfgOrder> oem = mfgOrders.overlappingOrders(MoType.OEM, MoStatus.CANCELLED, start, end);
        Ctx c = new Ctx(from, to, start, end, time.today(), lookup.itemMap(), lookup.partnerMap(), oem,
                decisions.findBySignedAtGreaterThanEqualAndSignedAtLessThan(start, end));
        List<Evidence> out = new ArrayList<>();
        List<AppUser> internal = users.enabledInternalCandidates().stream().filter(u -> !u.isPortal()).toList();
        out.add(organization(internal));
        out.add(qualification(c));
        out.add(responsibility(c));
        out.add(qso(c, internal));
        out.add(qsoDelegation(internal));
        out.add(oemAudit(c));
        out.add(oemList(c));
        out.add(contracts(c));
        Supervisions sv = supervisions(c);
        out.add(oemSupervision(c, sv));
        out.add(oemDisqualified(c, sv));
        out.add(oemRecords(c, sv));
        out.add(procedures(c));
        out.add(suppliedMaterials(c));
        List<Batch> released = releasedFgBatches(c);
        out.add(marketRelease(c, released));
        out.add(certificates(c, released));
        out.add(retainLocations(c));
        StorageData storage = storageData(c);
        out.add(retainPerBatch(c, released, storage));
        out.add(records(c));
        out.add(salesRecords(c));
        out.add(expiredStock(c, storage));
        out.add(salesReturns(c));
        List<Complaint> cs = complaints.findByReceivedDateBetween(from, to);
        // 按期间结束日（最晚今天）在任、账号还在用的指定人员
        Set<String> usable = internal.stream().map(AppUser::getUsername).collect(Collectors.toSet());
        List<com.cosmetic.scm.complaint.VigilanceStaff> assigned = vigilanceStaff.findAllByOrderByEndedOnAscIdDesc().stream()
                .filter(x -> usable.contains(x.getUsername())).toList();
        LocalDate asOf = to.isAfter(time.today()) ? time.today() : to;
        out.add(complaintsCheck(c, cs, com.cosmetic.scm.complaint.ComplaintChecks.onDuty(assigned, com.cosmetic.scm.domain.VigilanceDuty.COMPLAINT, asOf)));
        out.add(adverse(cs, com.cosmetic.scm.complaint.ComplaintChecks.onDuty(assigned, com.cosmetic.scm.domain.VigilanceDuty.ADVERSE, asOf), asOf));
        out.add(recallCheck(c));
        out = withProcedures(out, c.today());
        out.sort(Comparator.comparingInt(Evidence::itemNo));
        return out;
    }

    /**
     * 把制度覆盖并进各项：列出对应制度已建立（文件编号）还是缺，缺必备制度的项目标为要注意；
     * 只有可选制度（提供物料时才要）缺的，提示即可。原来没有核对的项目（第 3、5、18 项）也加上制度核对。
     */
    private List<Evidence> withProcedures(List<Evidence> base, LocalDate today) {
        List<ControlledDoc> active = docs.findByStatus(DocStatus.ACTIVE).stream().filter(d -> d.getProcedures() != null).toList();
        Map<Long, List<com.cosmetic.scm.plm.DocRevision>> byDoc = active.isEmpty() ? Map.of()
                : revisions.findByDocIdIn(active.stream().map(ControlledDoc::getId).toList()).stream()
                        .collect(Collectors.groupingBy(com.cosmetic.scm.plm.DocRevision::getDocId));
        List<com.cosmetic.scm.plm.ProcedureCoverage.Row> rows = com.cosmetic.scm.plm.ProcedureCoverage.compute(active, byDoc, today);
        Map<Integer, Evidence> byNo = new java.util.TreeMap<>();
        base.forEach(e -> byNo.put(e.itemNo(), e));
        Map<Integer, List<com.cosmetic.scm.plm.ProcedureCoverage.Row>> byItem = new java.util.TreeMap<>();
        rows.forEach(r -> r.items().forEach(no -> byItem.computeIfAbsent(no, k -> new ArrayList<>()).add(r)));
        byItem.forEach((no, list) -> {
            List<String> lines = new ArrayList<>();
            for (com.cosmetic.scm.plm.ProcedureCoverage.Row r : list) {
                switch (r.state()) {
                    case ESTABLISHED -> lines.add("制度“" + r.label() + "”已建立：" + r.docs().stream().map(x -> x.docCode() + " 第 " + x.currentRev() + " 版")
                            .collect(Collectors.joining("、")));
                    case DRAFTING -> lines.add("制度“" + r.label() + "”的文件还没生效" + (r.optional() ? "（提供物料时才要）" : ""));
                    default -> lines.add("制度“" + r.label() + "”还没有对应的受控文件" + (r.optional() ? "（提供物料时才要）" : ""));
                }
            }
            long missing = list.stream().filter(r -> !r.optional() && r.state() != com.cosmetic.scm.plm.ProcedureCoverage.State.ESTABLISHED).count();
            Evidence old = byNo.get(no);
            String note = missing > 0 ? "缺 " + missing + " 项制度的生效文件。" : "对应的制度都有生效文件。";
            if (old == null) {
                byNo.put(no, new Evidence(no, missing > 0 ? "WARN" : "OK", note + "制度是否执行到位请人工核对。", lines));
            } else {
                List<String> details = new ArrayList<>(old.details());
                details.addAll(lines);
                byNo.put(no, new Evidence(no, missing > 0 ? "WARN" : old.level(), old.summary() + (missing > 0 ? " " + note : ""), details));
            }
        });
        return new ArrayList<>(byNo.values());
    }

    // ---- 委托资格和受托生产企业 ----

    /** 期间内下过或在做委托单的受托厂。 */
    private Set<Long> activeFactories(Ctx c) {
        return c.orders().stream()
                .map(MfgOrder::getFactoryId).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    private Evidence qualification(Ctx c) {
        List<String> problems = new ArrayList<>();
        for (Long id : activeFactories(c)) {
            Partner p = c.partners().get(id);
            if (p == null) {
                continue;
            }
            if (p.getLicenseNo() == null || p.getLicenseNo().isBlank()) {
                problems.add(p.getName() + "：没有登记生产许可证编号");
            } else if (p.licenseExpired(c.today())) {
                problems.add(p.getName() + "：生产许可证 " + p.getLicenseNo() + " 已于 " + p.getLicenseExpiry() + " 过期");
            }
        }
        // 期间内委托生产的成品要有已完成的备案或注册（委托方是注册人或备案人）
        Set<Long> filed = filings.findByStatus(FilingStatus.FILED).stream().map(ProductFiling::getFgItemId).collect(Collectors.toSet());
        c.orders().stream()
                .map(MfgOrder::getProductId).distinct().filter(fg -> !filed.contains(c.items().get(fg).productItemId()))
                .forEach(fg -> problems.add(name(c, fg) + "：委托生产了，但系统里没有已完成的备案或注册"));
        // 实际生产方要在现行注册备案填报的生产企业里（注册备案资料管理规定第三十八、四十一条）
        var registrations = com.cosmetic.scm.plm.ProductRegistrations.of(filings, c.orders().stream().map(MfgOrder::getProductId).collect(Collectors.toSet()), c.today());
        var listed = com.cosmetic.scm.plm.FilingFactories.load(filingFactories, registrations.values().stream().map(com.cosmetic.scm.plm.ProductRegistrations.Status::filingId).toList());
        c.orders().stream().filter(m -> m.getStatus() != MoStatus.CANCELLED).filter(m -> com.cosmetic.scm.plm.FilingFactories.coverage(registrations.get(m.getProductId()), listed, m.getFactoryId())
                        == com.cosmetic.scm.domain.rules.RegistrationRule.Coverage.NOT_COVERED)
                .map(m -> name(c, m.getProductId()) + "：" + c.partners().get(m.getFactoryId()).getName() + " 不在现行注册备案填报的生产企业里").distinct().sorted().forEach(problems::add);
        // 眼部护肤类、儿童护肤类成品：受托厂许可项目要标注具备相应生产条件（按现在的主数据核对期间内的委托单）
        Set<String> special = new java.util.TreeSet<>();
        Set<String> seen = new java.util.HashSet<>();
        c.orders().stream().filter(m -> m.getMoType() == MoType.OEM && m.getStatus() != MoStatus.CANCELLED).forEach(m -> {
            Partner p = c.partners().get(m.getFactoryId());
            Item fg = c.items().get(m.getProductId());
            if (p == null || fg == null || com.cosmetic.scm.domain.rules.LicenseScope.required(fg.isEyeCare(), fg.isChildCare()).isEmpty()) {
                return;
            }
            special.add(fg.getName());
            List<String> missing = p.missingConditionsFor(fg);
            if (!missing.isEmpty() && seen.add(p.getId() + ":" + fg.getId())) {
                problems.add(p.getName() + "：委托生产 " + fg.getName() + "（" + String.join("、", missing) + "），许可项目没有标注具备相应生产条件（" + m.getMoNo() + " 等）");
            }
        });
        int factories = activeFactories(c).size();
        String scope = special.isEmpty() ? "期间内没有委托生产标为眼部护肤类、儿童护肤类的成品。"
                : "期间内委托生产的眼部护肤类、儿童护肤类成品（" + String.join("、", special) + "）已按受托厂许可项目的标注核对。";
        String manual = "成品类别标注是否准确、其他许可项目（生产单元）请人工核对。";
        if (problems.isEmpty()) {
            return new Evidence(2, "OK", "期间内 " + factories + " 家受托厂的生产许可证都已登记且在有效期内，委托生产的成品都有备案或注册。" + scope + manual, List.of());
        }
        return new Evidence(2, "WARN", problems.size() + " 处要注意。" + scope + manual, limit(problems));
    }

    /**
     * 第 1 项：登记的部门是否覆盖注册备案、生产质量管理、产品销售三个关键环节，负责人是在用账号；
     * 另看四类岗位有没有在用内部账号（没有登记部门时只能看这个）。
     */
    private Evidence organization(List<AppUser> internal) {
        Set<Role> roles = internal.stream().flatMap(u -> u.getRoles().stream()).collect(Collectors.toSet());
        List<String> missingRoles = new ArrayList<>();
        if (!roles.contains(Role.QSO) && !roles.contains(Role.MASTER_DATA)) missingRoles.add("注册备案");
        if (!roles.contains(Role.QA) && !roles.contains(Role.QSO)) missingRoles.add("质量");
        if (!roles.contains(Role.PRODUCTION) && !roles.contains(Role.PURCHASE)) missingRoles.add("生产或采购");
        if (!roles.contains(Role.SALES)) missingRoles.add("销售");
        OrgService.DeptCheck depts = org.deptCheck();
        List<String> problems = new ArrayList<>(depts.problems());
        if (!missingRoles.isEmpty()) {
            problems.add("以下岗位缺在用内部账号：" + String.join("、", missingRoles));
        }
        List<String> details = new ArrayList<>(problems);
        for (OrgService.DeptView d : depts.active()) {
            details.add(d.name() + "：负责 " + d.functionLabels() + "，负责人 " + d.head().name() + "，管理人员 " + d.staff().size() + " 人");
        }
        String scope = depts.active().isEmpty() ? "" : "在用部门 " + depts.active().size() + " 个。";
        if (problems.isEmpty()) {
            return new Evidence(1, "OK", scope + "注册备案、生产质量管理、产品销售都有负责部门和负责人，四类岗位均有在用内部账号。组织机构与产品和委托生产规模是否相适应请人工核对。", limit(details));
        }
        return new Evidence(1, "WARN", scope + problems.size() + " 处要注意。", limit(details));
    }

    /**
     * 第 3 项：法定代表人（主体责任规定第五条）已登记、有任职证明；被委托人有授权委托书扫描件（第六条）；
     * 在用部门都写了书面职责（部门登记要求必填）；质量安全负责人定期评估各部门落实责任制的情况并报告法定代表人（第十二条）。制度覆盖（质量安全责任制）由 withProcedures 并进来。
     */
    private Evidence responsibility(Ctx c) {
        OrgService.RepCheck rep = org.repCheck();
        OrgService.DeptCheck depts = org.deptCheck();
        List<String> problems = new ArrayList<>(rep.problems());
        if (depts.active().isEmpty()) {
            problems.add("还没有登记部门和书面职责");
        }
        DeptAssessmentService.Check assessed = deptAssessments.check(c.to().isAfter(c.today()) ? c.today() : c.to());
        if (!assessed.ok()) {
            problems.add(assessed.detail());
        }
        List<String> details = new ArrayList<>(problems);
        if (assessed.ok()) {
            details.add(assessed.detail());
        }
        if (rep.current() != null) {
            details.add(rep.current().titleLabel() + " " + rep.current().personName() + "，" + rep.current().appointedOn() + " 任职");
        }
        for (OrgService.ProxyView p : rep.inEffect()) {
            details.add("被委托人 " + p.personName() + "（" + p.jobTitle() + "），" + p.validFrom() + (p.validTo() == null ? " 起长期" : " 至 " + p.validTo())
                    + "，职责：" + p.duties());
        }
        depts.active().forEach(d -> details.add(d.name() + " 职责：" + d.duties()));
        if (problems.isEmpty()) {
            return new Evidence(3, "OK", "已登记" + rep.current().titleLabel() + "和 " + depts.active().size() + " 个部门的书面职责"
                    + (rep.inEffect().isEmpty() ? "" : "，被委托人有授权委托书") + "。各岗位是否逐级履责请人工核对。", limit(details));
        }
        return new Evidence(3, "WARN", problems.size() + " 处要注意。", limit(details));
    }

    /**
     * 第 4 项：现任质量安全负责人的任职档案；有质量安全负责人角色的账号要么是现任、要么有生效授权（第 5 项另列授权）；
     * 按自查期间结束日（最晚今天）核对向法定代表人的书面报告有没有逾期、有没有签收，以及企业对其考核评估、上一年 40 学时培训（主体责任规定第二十一、二十二条）。
     */
    private Evidence qso(Ctx c, List<AppUser> internal) {
        var cur = qsoAppointments.findFirstByStatus(com.cosmetic.scm.domain.AppointmentStatus.ACTIVE).orElse(null);
        List<String> details = new ArrayList<>();
        List<String> problems = unauthorizedQso(cur, internal);
        // 主体责任规定第十六条：注册备案资料、年度报告提交前由质量安全负责人审核
        List<String> filing = com.cosmetic.scm.plm.AnnualReportChecks.problems(filings, annualReports, filingReviews, c.items(), c.from(), c.to(), c.today());
        // 第十七条：首次生产前和定期的生产一致性审核
        LocalDate asOf = c.to().isAfter(c.today()) ? c.today() : c.to();
        List<String> consistent = consistency.problems(c.orders(), c.items(), c.partners(), c.start(), c.end(), asOf);
        if (cur == null) {
            details.addAll(problems);
            details.addAll(filing);
            details.addAll(consistent);
            return new Evidence(4, "WARN", "还没有登记生效的质量安全负责人任职档案（专业、经验年限、任命文件）。", limit(details));
        }
        details.add(cur.getPersonName() + "（" + cur.getUsername() + "）：" + cur.getMajorField().getLabel()
                + (cur.getMajorDetail() == null ? "" : " " + cur.getMajorDetail()) + "，经验 " + cur.getYearsExperience() + " 年，" + cur.getAppointedOn() + " 任职");
        details.addAll(problems);
        QsoReportService.Check report = qsoReportService.check(asOf);
        details.add(report.detail());
        report.unreceived().forEach(r -> details.add("报告 " + r.reportNo() + "（" + r.reportOn() + "）待法定代表人签收"));
        QsoEvaluationService.Check evaluation = qsoEvaluationService.check(asOf);
        details.add(evaluation.detail());
        details.add(evaluation.lastYearDetail());
        details.addAll(filing);
        details.addAll(consistent);
        boolean ok = problems.isEmpty() && report.ok() && filing.isEmpty() && consistent.isEmpty() && evaluation.ok() && !evaluation.lastYearShort();
        return new Evidence(4, ok ? "OK" : "WARN", (problems.isEmpty() ? "现任质量安全负责人有任职档案，有质量安全负责人角色的账号都是现任或有生效授权。"
                : problems.size() + " 个账号有质量安全负责人角色，却不是现任也没有生效授权。") + report.detail() + evaluation.detail()
                + (evaluation.lastYearShort() ? evaluation.lastYearDetail() : "")
                + (filing.isEmpty() ? "期间内提交的注册备案资料都有提交前审核记录，没有漏报的年度报告。" : "注册备案资料审核和年度报告有 " + filing.size() + " 处要注意。")
                + (consistent.isEmpty() ? "期间内投产的委托产品没有发现生产一致性审核缺漏。" : "生产一致性审核有 " + consistent.size() + " 处要注意。") + "其他履职情况请人工核对。", limit(details));
    }

    /** 第 5 项：协助履职授权和监督记录。 */
    private Evidence qsoDelegation(List<AppUser> internal) {
        LocalDate today = time.today();
        var cur = qsoAppointments.findFirstByStatus(com.cosmetic.scm.domain.AppointmentStatus.ACTIVE).orElse(null);
        List<QsoDelegation> active = qsoDelegations.findByStatus(com.cosmetic.scm.domain.DelegationStatus.ACTIVE).stream()
                .filter(d -> !today.isBefore(d.getValidFrom()) && !today.isAfter(d.getValidTo())).toList();
        List<String> unauthorized = unauthorizedQso(cur, internal);
        if (active.isEmpty()) {
            if (cur == null) {
                return new Evidence(5, "WARN", "还没有现任质量安全负责人。", unauthorized);
            }
            return unauthorized.isEmpty()
                    ? new Evidence(5, "OK", "没有生效中的协助履职授权，质量安全负责人独立履职。", List.of())
                    : new Evidence(5, "WARN", "没有生效中的协助履职授权，另有 " + unauthorized.size() + " 个负责人账号没有授权。", unauthorized);
        }
        Map<Long, LocalDate> last = new HashMap<>();
        reviewsOf(active).forEach(r -> last.merge(r.getDelegationId(), r.getReviewDate(), (a, b) -> a.isAfter(b) ? a : b));
        List<String> details = new ArrayList<>();
        int due = 0;
        int unreviewed = 0;
        for (QsoDelegation d : active) {
            LocalDate since = last.getOrDefault(d.getId(), d.getValidFrom());
            boolean late = since.plusMonths(QsoService.REVIEW_MONTHS).isBefore(today);
            due += late ? 1 : 0;
            if (!last.containsKey(d.getId())) unreviewed++;
            details.add(d.getDelegationNo() + " " + d.getDelegateUsername() + "，" + d.getValidFrom() + " 至 " + d.getValidTo()
                    + (last.containsKey(d.getId()) ? "，最近监督 " + last.get(d.getId()) : "，还没有监督记录") + (late ? "（超过 " + QsoService.REVIEW_MONTHS + " 个月没有监督）" : ""));
        }
        long noConsent = active.stream().filter(d -> d.getConsentOn() == null || d.getDelegateQualification() == null).count();
        active.stream().filter(d -> d.getConsentOn() == null || d.getDelegateQualification() == null)
                .forEach(d -> details.add(0, d.getDelegationNo() + " " + d.getDelegateUsername() + "：没有登记法定代表人书面同意或被授权人的资质和履职能力"));
        details.addAll(unauthorized);
        boolean warn = due > 0 || noConsent > 0 || !unauthorized.isEmpty();
        return new Evidence(5, warn ? "WARN" : "OK", "生效中的协助履职授权 " + active.size() + " 份" + (due > 0 ? "，" + due + " 份超过 " + QsoService.REVIEW_MONTHS + " 个月没有监督记录" : unreviewed > 0 ? "，" + unreviewed + " 份尚无监督记录，未超期" : "，都有近期监督记录")
                + (noConsent > 0 ? "，" + noConsent + " 份没有登记法定代表人书面同意" : "，都有法定代表人书面同意") + "。", limit(details));
    }

    private List<QsoDelegationReview> reviewsOf(List<QsoDelegation> list) {
        return qsoReviews.findByDelegationIdInOrderByReviewDateAscIdAsc(list.stream().map(QsoDelegation::getId).toList());
    }

    /** 有质量安全负责人角色、却不是现任也没有生效授权的账号。 */
    private List<String> unauthorizedQso(QsoAppointment cur, List<AppUser> internal) {
        LocalDate today = time.today();
        java.util.Set<String> delegated = qsoDelegations.findByStatus(com.cosmetic.scm.domain.DelegationStatus.ACTIVE).stream()
                .filter(d -> !today.isBefore(d.getValidFrom()) && !today.isAfter(d.getValidTo())).map(QsoDelegation::getDelegateUsername).collect(Collectors.toSet());
        return internal.stream().filter(u -> u.hasRole(Role.QSO))
                .filter(u -> (cur == null || !cur.getUsername().equals(u.getUsername())) && !delegated.contains(u.getUsername()))
                .map(u -> (u.getDisplayName() == null ? u.getUsername() : u.getDisplayName() + "（" + u.getUsername() + "）") + "：有质量安全负责人角色，但不是现任，也没有生效授权")
                .sorted().toList();
    }

    private Evidence oemAudit(Ctx c) {
        Set<Long> active = activeFactories(c);
        Map<Long, List<SupplierAudit>> byPartner = active.isEmpty() ? Map.of()
                : audits.findByPartnerIdIn(active).stream().collect(Collectors.groupingBy(SupplierAudit::getPartnerId));
        List<String> problems = new ArrayList<>();
        // 委托生产前就要审核：首次委托在期间内的，按首次下单日核对
        Map<Long, LocalDate> firstOrder = new HashMap<>();
        if (!active.isEmpty()) {
            mfgOrders.summarizeOemOrders().forEach(s -> firstOrder.merge(s.getFactoryId(), s.getFirstOrderAt().toLocalDate(), (a, b) -> a.isBefore(b) ? a : b));
        }
        List<String> manual = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        for (Long id : active) {
            Partner p = c.partners().get(id);
            if (p == null || p.getKind() != com.cosmetic.scm.domain.PartnerKind.OEM) {
                continue;
            }
            List<SupplierAudit> list = byPartner.getOrDefault(id, List.of()).stream()
                    .sorted(Comparator.comparing(SupplierAudit::getAuditDate).reversed()).toList();
            if (list.isEmpty()) {
                problems.add(p.getName() + "：没有审核记录");
            } else if (list.get(0).getResult() == AuditResult.FAIL) {
                problems.add(p.getName() + "：最近一次审核（" + list.get(0).getAuditDate() + "）不合格");
            } else if (list.get(0).getNextAuditDate() != null && list.get(0).getNextAuditDate().isBefore(c.today())) {
                problems.add(p.getName() + "：下次审核日期 " + list.get(0).getNextAuditDate() + " 已过");
            }
            LocalDate first = firstOrder.get(id);
            if (!list.isEmpty() && first != null && !first.isBefore(c.from()) && !first.isAfter(c.to())
                    && list.stream().noneMatch(x -> !x.getAuditDate().isAfter(first) && x.getResult() != AuditResult.FAIL)) {
                problems.add(p.getName() + "：" + first + " 首次委托生产，下单前没有合格的审核记录");
            }
            if (!list.isEmpty()) {
                SupplierAudit last = list.get(0);
                if (last.getSystemResult() == null) {
                    manual.add(p.getName() + "：最近一次审核（" + last.getAuditDate() + "）没有分开记质量管理体系运行和生产能力，请人工核对审核报告");
                } else {
                    lines.add(p.getName() + "：" + last.getAuditDate() + " 审核" + last.getResult().getLabel() + "，质量管理体系" + last.getSystemResult().getLabel()
                            + "，生产能力" + last.getCapacityResult().getLabel());
                }
            }
        }
        List<String> details = new ArrayList<>(problems);
        details.addAll(manual);
        details.addAll(lines);
        if (!problems.isEmpty()) {
            return new Evidence(6, "WARN", problems.size() + " 处受托厂的审核要注意。", limit(details));
        }
        if (!manual.isEmpty()) {
            return new Evidence(6, "INFO", "期间内委托生产的受托厂都有审核记录，" + manual.size() + " 家没有分开记体系和产能，请人工核对。", limit(details));
        }
        return new Evidence(6, "OK", "期间内委托生产的受托厂都有审核记录，最近一次合格且没过下次审核日期。", limit(details));
    }

    private Evidence oemList(Ctx c) {
        List<OemRoster.Row> rows = OemRoster.load(oemContracts, oemContractProducts, mfgOrders, attachments, audits,
                ids -> ids.stream().map(c.items()::get).filter(Objects::nonNull).toList(),
                ids -> ids.stream().map(c.partners()::get).filter(Objects::nonNull).toList(), c.today());
        Set<Long> active = activeFactories(c);
        Set<Long> checked = new java.util.HashSet<>();
        List<String> problems = new ArrayList<>();
        List<String> details = new ArrayList<>();
        for (var r : rows) {
            String factory = r.factoryName() + marked(c.partners().get(r.factoryId())) + (r.disabled() ? "，已停用" : "");
            if (active.contains(r.factoryId()) && checked.add(r.factoryId())) {
                List<String> gaps = r.missing();
                if (!gaps.isEmpty()) {
                    problems.add(factory + "：缺" + String.join("、", gaps));
                }
            }
            details.add(r.fgCode() + " " + r.fgName() + (r.filingNo() == null ? "" : "（" + r.filingNo() + "）") + " · " + factory
                    + "，许可证 " + (r.licenseNo() == null ? "未登记" : r.licenseNo())
                    + (r.licenseExpiry() == null ? "" : "，有效期至 " + r.licenseExpiry())
                    + (r.address() == null ? "" : "，地址 " + r.address()) + (r.contact() == null ? "" : "，联系方式 " + r.contact())
                    + (r.contracts().isEmpty() ? "，无已签批合同" : "，" + r.contractText())
                    + "，累计委托 " + r.orderCount() + " 单"
                    + (r.orderCount() == 0 ? "" : "（首次 " + r.firstOrderDate() + "，最近 " + r.lastOrderDate() + "）")
                    + "，管理档案" + (r.archive().complete() ? "完整" : "不完整"));
        }
        String scope = "名录 " + rows.size() + " 行，期间内有业务的受托厂 " + active.size() + " 家。";
        if (!problems.isEmpty()) {
            String summary = scope + problems.size() + " 家缺少企业信息或管理档案。";
            problems.addAll(details);
            return new Evidence(7, "WARN", summary, limit(problems));
        }
        return new Evidence(7, "OK", scope + "期间内未发现企业信息或管理档案缺项。", limit(details));
    }

    private static String marked(Partner p) {
        List<String> m = com.cosmetic.scm.domain.rules.LicenseScope.required(p.isLicenseEyeCare(), p.isLicenseChildCare());
        return m.isEmpty() ? "" : "，许可项目标注具备" + String.join("、", m) + "生产条件";
    }

    /**
     * 第 8 项：期间内下的和还没完成的委托单，下单时有没有覆盖这个成品的有效委托生产合同；执行中的合同约定的物料采购分工和现行 BOM 是否一致。
     * 合同条款是否履行仍要人工核对。
     */
    private Evidence contracts(Ctx c) {
        List<MfgOrder> list = c.orders().stream().filter(m -> m.getMoType() == MoType.OEM && m.getStatus() != MoStatus.CANCELLED
                && (c.in(m.getCreatedAt()) || m.getStatus() == MoStatus.PLANNED || m.getStatus() == MoStatus.ISSUED)).toList();
        Set<Long> factories = new java.util.HashSet<>(activeFactories(c));
        list.stream().map(MfgOrder::getFactoryId).filter(Objects::nonNull).forEach(factories::add);
        List<com.cosmetic.scm.oemcontract.OemContract> signed = factories.isEmpty() ? List.of()
                : oemContracts.findByFactoryIdInAndStatusIn(factories, com.cosmetic.scm.oemcontract.OemContractTerms.APPROVED);
        List<com.cosmetic.scm.domain.rules.ContractCoverage.Term> terms = com.cosmetic.scm.oemcontract.OemContractTerms.terms(signed, oemContractProducts);
        List<String> problems = new ArrayList<>();
        for (MfgOrder m : list) {
            if (com.cosmetic.scm.domain.rules.ContractCoverage.covering(terms, m.getFactoryId(), m.getProductId(), m.getStage(), m.getCreatedAt()).isEmpty()) {
                Partner f = c.partners().get(m.getFactoryId());
                problems.add(m.getMoNo() + "：" + name(c, m.getFgItemId()) + "（" + (f == null ? "" : f.getName()) + "）" + m.getCreatedAt().toLocalDate()
                        + " 下单时没有覆盖这个成品的有效委托生产合同");
            }
        }
        Map<Long, com.cosmetic.scm.domain.rules.ContractCoverage.Term> termById = terms.stream()
                .collect(Collectors.toMap(com.cosmetic.scm.domain.rules.ContractCoverage.Term::id, t -> t));
        List<com.cosmetic.scm.oemcontract.OemContract> inForce = signed.stream().filter(x -> termById.get(x.getId()).inForce(c.today()))
                .sorted(Comparator.comparing(com.cosmetic.scm.oemcontract.OemContract::getContractNo)).toList();
        Map<Long, List<com.cosmetic.scm.domain.rules.ContractCoverage.Line>> bom = com.cosmetic.scm.oemcontract.OemContractTerms.bomLines(boms, bomLines,
                inForce.stream().flatMap(x -> termById.get(x.getId()).products().keySet().stream()).collect(Collectors.toSet()), c.items());
        List<String> lines = new ArrayList<>();
        for (com.cosmetic.scm.oemcontract.OemContract x : inForce) {
            Map<Long, com.cosmetic.scm.domain.MoStage> products = termById.get(x.getId()).products();
            for (Long fg : products.keySet()) {
                com.cosmetic.scm.domain.rules.ContractCoverage.supplyMismatches(name(c, fg), x.getRmSupply(), x.getPkSupply(), products.get(fg), bom.getOrDefault(fg, List.of()))
                        .forEach(s -> problems.add(x.getContractNo() + " " + s));
            }
            Partner f = c.partners().get(x.getFactoryId());
            List<String> unconfirmed = com.cosmetic.scm.oemcontract.OemContractTerms.missingClauses(x).stream()
                    .map(com.cosmetic.scm.oemcontract.OemContractService.CLAUSES::get).toList();
            if (!unconfirmed.isEmpty()) {
                problems.add(x.getContractNo() + "：还没确认合同里写了“" + String.join("”“", unconfirmed) + "”");
            }
            lines.add("执行中：" + x.getContractNo() + " " + (f == null ? "" : f.getName()) + "，" + x.getValidFrom() + " 至 " + x.getValidTo() + "，" + products.size() + " 个成品");
        }
        List<String> details = new ArrayList<>(problems);
        details.addAll(lines);
        if (!problems.isEmpty()) {
            return new Evidence(8, "WARN", problems.size() + " 处要注意。合同条款是否履行请人工核对。", limit(details));
        }
        if (list.isEmpty()) {
            return new Evidence(8, "INFO", "期间内没有委托单。" + (inForce.isEmpty() ? "" : "执行中的委托生产合同 " + inForce.size() + " 份。"), limit(details));
        }
        return new Evidence(8, "OK", "期间内 " + list.size() + " 张委托单下单时都有覆盖该成品的有效委托生产合同"
                + (inForce.isEmpty() ? "。" : "，执行中合同约定的物料采购分工和现行 BOM 一致。") + "合同条款是否履行请人工核对。", limit(details));
    }

    /** 期间内（按监督日期）提交了或审核过的受托生产监督，和它们发现的问题、转出的 CAPA。 */
    private record Supervisions(List<com.cosmetic.scm.oemsupervision.OemSupervision> list,
                                Map<Long, List<com.cosmetic.scm.oemsupervision.OemSupervisionFinding>> findings, Map<Long, Capa> capas) {

        List<com.cosmetic.scm.oemsupervision.OemSupervisionFinding> of(Long id) {
            return findings.getOrDefault(id, List.of());
        }

        /** 转了 CAPA、CAPA 还没验证的问题。 */
        boolean capaOpen(com.cosmetic.scm.oemsupervision.OemSupervisionFinding f) {
            Capa x = f.getCapaId() == null ? null : capas.get(f.getCapaId());
            return x != null && x.getStatus() != com.cosmetic.scm.domain.CapaStatus.VERIFIED;
        }
    }

    private Supervisions supervisions(Ctx c) {
        List<com.cosmetic.scm.oemsupervision.OemSupervision> list = oemSupervisions.findBySupervisedOnBetweenAndStatusInOrderBySupervisedOnAscIdAsc(c.from(), c.to(),
                com.cosmetic.scm.oemsupervision.OemSupervisionService.EFFECTIVE);
        if (list.isEmpty()) {
            return new Supervisions(List.of(), Map.of(), Map.of());
        }
        Map<Long, List<com.cosmetic.scm.oemsupervision.OemSupervisionFinding>> byId = oemFindings.findBySupervisionIdInOrderBySupervisionIdAscSeqAsc(
                list.stream().map(com.cosmetic.scm.oemsupervision.OemSupervision::getId).toList()).stream()
                .collect(Collectors.groupingBy(com.cosmetic.scm.oemsupervision.OemSupervisionFinding::getSupervisionId));
        Map<Long, Capa> capaMap = capas.findAllById(byId.values().stream().flatMap(List::stream).map(com.cosmetic.scm.oemsupervision.OemSupervisionFinding::getCapaId)
                .filter(Objects::nonNull).distinct().toList()).stream().collect(Collectors.toMap(Capa::getId, Function.identity()));
        return new Supervisions(list, byId, capaMap);
    }

    private static String svLine(Ctx c, com.cosmetic.scm.oemsupervision.OemSupervision s, Map<Long, MfgOrder> mos) {
        Partner f = c.partners().get(s.getFactoryId());
        MfgOrder m = s.getMoId() == null ? null : mos.get(s.getMoId());
        return s.getSupervisionNo() + " " + s.getSupervisedOn() + " " + (f == null ? "" : f.getName()) + " " + s.getMethod().getLabel()
                + (m == null ? "" : "（委托单 " + m.getMoNo() + "）") + (s.getStatus() == com.cosmetic.scm.domain.SupervisionStatus.SUBMITTED ? "，待审核" : "");
    }

    /**
     * 第 9 项：期间内有委托生产的受托厂都要有监督记录（驻厂、现场检查、调阅记录、远程视频），提交了的都要审核；
     * 列出发现的问题和还没验证的 CAPA，以及完工的委托单里有多少张有针对本单的监督。
     */
    private Evidence oemSupervision(Ctx c, Supervisions sv) {
        long completed = c.orders().stream().filter(m -> m.getMoType() == MoType.OEM && m.getStatus() == MoStatus.COMPLETED && c.in(m.getCompletedAt())).count();
        Map<Long, Batch> byId = batchesOf(c.decisionsInPeriod());
        long oemReleases = c.decisionsInPeriod().stream().filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.RELEASED)
                .map(d -> byId.get(d.getBatchId())).filter(b -> b != null && b.isOemReleased()).count();
        Set<Long> active = activeFactories(c);
        Set<Long> supervised = sv.list().stream().map(com.cosmetic.scm.oemsupervision.OemSupervision::getFactoryId).collect(Collectors.toSet());
        Set<Long> coveredMo = sv.list().stream().map(com.cosmetic.scm.oemsupervision.OemSupervision::getMoId).filter(Objects::nonNull).collect(Collectors.toSet());
        long completedCovered = c.orders().stream().filter(m -> m.getMoType() == MoType.OEM && m.getStatus() == MoStatus.COMPLETED && c.in(m.getCompletedAt())
                && coveredMo.contains(m.getId())).count();
        List<String> problems = new ArrayList<>();
        active.stream().filter(id -> !supervised.contains(id)).map(id -> c.partners().get(id)).filter(Objects::nonNull)
                .sorted(Comparator.comparing(Partner::getCode)).forEach(p -> problems.add(p.getName() + "：期间内有委托生产，没有监督记录"));
        long pending = sv.list().stream().filter(s -> s.getStatus() == com.cosmetic.scm.domain.SupervisionStatus.SUBMITTED).count();
        if (pending > 0) {
            problems.add(pending + " 份监督记录还没有质量安全负责人审核");
        }
        Map<Long, MfgOrder> mos = new HashMap<>();
        c.orders().forEach(m -> mos.put(m.getId(), m));
        List<String> details = new ArrayList<>(problems);
        Map<com.cosmetic.scm.domain.SupervisionMethod, Long> byMethod = sv.list().stream()
                .collect(Collectors.groupingBy(com.cosmetic.scm.oemsupervision.OemSupervision::getMethod, () -> new java.util.EnumMap<>(com.cosmetic.scm.domain.SupervisionMethod.class),
                        Collectors.counting()));
        int findingCount = 0;
        int major = 0;
        for (com.cosmetic.scm.oemsupervision.OemSupervision s : sv.list()) {
            for (com.cosmetic.scm.oemsupervision.OemSupervisionFinding f : sv.of(s.getId())) {
                findingCount++;
                major += f.getSeverity() == com.cosmetic.scm.domain.FindingSeverity.MAJOR ? 1 : 0;
                if (sv.capaOpen(f)) {
                    Capa x = sv.capas().get(f.getCapaId());
                    details.add(s.getSupervisionNo() + " 问题 " + f.getSeq() + "（" + f.getSeverity().getLabel() + "）：CAPA " + x.getCapaNo() + " " + x.getStatus().getLabel());
                }
            }
        }
        sv.list().stream().sorted(Comparator.comparing(com.cosmetic.scm.oemsupervision.OemSupervision::getSupervisedOn).reversed()).limit(10)
                .forEach(s -> details.add(svLine(c, s, mos)));
        String counts = sv.list().isEmpty() ? "" : "共 " + sv.list().size() + " 次（" + byMethod.entrySet().stream().map(e -> e.getKey().getLabel() + " " + e.getValue())
                .collect(Collectors.joining("、")) + "），发现问题 " + findingCount + " 个" + (major > 0 ? "（重大 " + major + " 个）" : "") + "，都已当场纠正或转 CAPA";
        String tail = "期间内委托生产完工 " + completed + " 单，其中 " + completedCovered + " 单有针对本单的监督；上市放行时审核过受托厂出厂放行记录的 " + oemReleases + " 批。";
        if (active.isEmpty() && sv.list().isEmpty()) {
            return new Evidence(9, "INFO", "期间内没有委托生产，也没有监督记录。", List.of());
        }
        if (!problems.isEmpty()) {
            String head = problems.size() <= 3 ? String.join("；", problems) + "。" : problems.size() + " 处要注意。";
            return new Evidence(9, "WARN", head + (counts.isEmpty() ? "" : "期间内监督" + counts + "。") + tail, limit(details));
        }
        return new Evidence(9, "OK", "期间内委托生产的 " + active.size() + " 家受托厂都有监督记录，都已审核：" + counts + "。" + tail, limit(details));
    }

    /**
     * 第 10 项：受托厂条件变化都要评估，停止委托的不能还有没完成的委托单；已停用的受托厂不能还有没完成的委托单；期间内监督发现重大问题、CAPA 还没验证、又还有在做的委托单的受托厂，要评估是否停止委托。
     */
    private Evidence oemDisqualified(Ctx c, Supervisions sv) {
        List<MfgOrder> open = c.orders().stream().filter(m -> m.getMoType() == MoType.OEM && (m.getStatus() == MoStatus.PLANNED || m.getStatus() == MoStatus.ISSUED)).toList();
        List<String> problems = new ArrayList<>(open.stream()
                .filter(m -> {
                    Partner p = c.partners().get(m.getFactoryId());
                    return p != null && !p.isQualified();
                }).map(m -> m.getMoNo() + "：受托厂 " + c.partners().get(m.getFactoryId()).getName() + " 已停用，委托单还没完成").toList());
        Set<Long> withOpen = open.stream().map(MfgOrder::getFactoryId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, List<String>> risky = new java.util.TreeMap<>();
        for (com.cosmetic.scm.oemsupervision.OemSupervision s : sv.list()) {
            for (com.cosmetic.scm.oemsupervision.OemSupervisionFinding f : sv.of(s.getId())) {
                if (f.getSeverity() == com.cosmetic.scm.domain.FindingSeverity.MAJOR && sv.capaOpen(f) && withOpen.contains(s.getFactoryId())) {
                    risky.computeIfAbsent(s.getFactoryId(), k -> new ArrayList<>()).add(s.getSupervisionNo() + " 问题 " + f.getSeq());
                }
            }
        }
        risky.forEach((id, list) -> {
            Partner p = c.partners().get(id);
            problems.add((p == null ? String.valueOf(id) : p.getName()) + "：监督发现的重大问题（" + String.join("、", list)
                    + "）整改还没验证，还有在做的委托单，请评估是否需要停止委托");
        });
        List<String> details = new ArrayList<>();
        // 期间结束后才评估的，按那天还没评估算；撤回的不算
        for (com.cosmetic.scm.oemsupervision.OemChange x : oemChanges.findByFoundOnBetweenOrderByIdDesc(LocalDate.of(1000, 1, 1), c.to())) {
            if (x.getStatus() == com.cosmetic.scm.domain.OemChangeStatus.CANCELLED) {
                continue;
            }
            String line = x.getChangeNo() + "：" + c.partners().get(x.getFactoryId()).getName() + " " + x.getFoundOn() + " 发现条件变化，";
            boolean assessed = x.getAssessedAt() != null && x.getAssessedAt().isBefore(c.end());
            if (!assessed) {
                problems.add(line + "期间结束时还没有评估");
            } else if (x.getStatus() == com.cosmetic.scm.domain.OemChangeStatus.STOPPED && withOpen.contains(x.getFactoryId())) {
                problems.add(line + "已停止委托，还有没完成的委托单，处理安排：" + x.getOrdersPlan());
            } else if (!x.getFoundOn().isBefore(c.from())) {
                details.add(line + "评估结论：" + x.getStatus().getLabel());
            }
        }
        // 停止委托以后受托厂手里还有我们的料，要清点后退回或销毁；看的是现在的库存
        List<com.cosmetic.scm.oemsupervision.OemChange> stopped = oemChanges.findByStatusOrderById(com.cosmetic.scm.domain.OemChangeStatus.STOPPED).stream()
                .filter(x -> !x.getFoundOn().isAfter(c.to())).toList();
        if (!stopped.isEmpty()) {
            Map<Long, Long> left = consignment.all().stream().collect(Collectors.groupingBy(com.cosmetic.scm.production.ConsignmentStock.Line::factoryId, Collectors.counting()));
            stopped.stream().map(com.cosmetic.scm.oemsupervision.OemChange::getFactoryId).distinct().filter(left::containsKey).forEach(id -> problems.add(
                    c.partners().get(id).getName() + "：已停止委托，寄存仓现在还有 " + left.get(id) + " 批物料没有退回或销毁"));
        }
        details.addAll(0, problems);
        return problems.isEmpty()
                ? new Evidence(10, "OK", "没有已停用的受托厂还有未完成的委托单；在做委托单的受托厂没有未验证整改的重大监督问题；登记的受托厂条件变化都已评估。"
                        + "有没有漏登记的变化请人工核对。", limit(details))
                : new Evidence(10, "WARN", problems.size() + " 处要注意。", limit(details));
    }

    /** 第 18 项：期间内调阅或检查受托方生产质量记录的监督（方式“调阅记录”或环节含“生产质量记录”）。 */
    private Evidence oemRecords(Ctx c, Supervisions sv) {
        List<com.cosmetic.scm.oemsupervision.OemSupervision> reviews = sv.list().stream()
                .filter(s -> s.getMethod() == com.cosmetic.scm.domain.SupervisionMethod.RECORD_REVIEW
                        || (s.getScopes() != null && List.of(s.getScopes().split(",")).contains(com.cosmetic.scm.domain.SupervisionScope.RECORDS.name())))
                .sorted(Comparator.comparing(com.cosmetic.scm.oemsupervision.OemSupervision::getSupervisedOn).reversed()).toList();
        Map<Long, MfgOrder> mos = new HashMap<>();
        c.orders().forEach(m -> mos.put(m.getId(), m));
        // 委托方提供物料的，进货查验记录按合同约定由谁保存
        List<String> noKeeper = new ArrayList<>();
        List<String> keepers = new ArrayList<>();
        Set<Long> factories = activeFactories(c);
        if (!factories.isEmpty()) {
            for (com.cosmetic.scm.oemcontract.OemContract x : oemContracts.findByFactoryIdInAndStatusIn(factories, List.of(com.cosmetic.scm.domain.ContractStatus.ACTIVE))) {
                if (x.getValidFrom().isAfter(c.today()) || x.getValidTo().isBefore(c.today())) {
                    continue;
                }
                if (com.cosmetic.scm.oemcontract.OemContractTerms.keeperMissing(x)) {
                    noKeeper.add(x.getContractNo() + "：有委托方提供的物料，还没登记进货查验记录由谁保存");
                } else if (x.getRecordKeeper() != null) {
                    keepers.add(x.getContractNo() + "：物料进货查验记录" + x.getRecordKeeper().getLabel());
                }
            }
        }
        List<String> details = new ArrayList<>(noKeeper);
        details.addAll(keepers);
        reviews.forEach(s -> details.add(svLine(c, s, mos)));
        if (activeFactories(c).isEmpty() && reviews.isEmpty()) {
            return new Evidence(18, "INFO", "期间内没有委托生产。委托方提供物料的，相关记录的保存安排请对照委托生产合同核对。", List.of());
        }
        if (reviews.isEmpty()) {
            return new Evidence(18, "WARN", "期间内有委托生产，但没有调阅或检查受托方生产质量记录的监督记录（在“受托生产监督”里登记方式“调阅记录”，或环节勾“生产质量记录”）。",
                    limit(details));
        }
        if (!noKeeper.isEmpty()) {
            return new Evidence(18, "WARN", "期间内调阅或检查受托方生产质量记录 " + reviews.size() + " 次。" + noKeeper.size() + " 份合同没登记物料进货查验记录由谁保存。", limit(details));
        }
        return new Evidence(18, "OK", "期间内调阅或检查受托方生产质量记录 " + reviews.size() + " 次。委托方提供物料的，相关记录的保存安排请对照委托生产合同核对。", limit(details));
    }

    // ---- 制度和物料 ----

    /**
     * 第 11 项：在用受控文件；从业人员健康检查、上岗考核和培训计划（GMP 第十、十一条），按期间结束日（最晚今天）核对。
     * 自查所有内部岗位都能看，只写人数，不带姓名和健康结论。制度覆盖由 withProcedures 并进来。
     */
    private Evidence procedures(Ctx c) {
        List<ControlledDoc> active = docs.findByStatus(DocStatus.ACTIVE);
        Map<String, Long> byCat = active.stream().collect(Collectors.groupingBy(d -> d.getCategory().getLabel(), Collectors.counting()));
        LocalDate day = c.to().isAfter(c.today()) ? c.today() : c.to();
        List<String> people = com.cosmetic.scm.staff.StaffChecks.problems(staffMembers, healthChecks, trainingAttendees, trainingPlans, trainingItems,
                trainingSessions, c.from(), day);
        // 期间内的有因启动自查（主体责任规定第十九条），只列出来，不改结论
        List<String> annual = annualSelfCheck(day);
        List<String> details = new ArrayList<>(annual);
        details.addAll(people);
        causeChecks.findByHappenedOnBetweenOrderByIdDesc(c.from(), c.to()).stream().filter(k -> k.getStatus() != com.cosmetic.scm.domain.CauseCheckStatus.CANCELLED)
                .forEach(k -> details.add("有因启动自查 " + k.getCheckNo() + "：" + k.getCause().getLabel() + "，" + k.getStatus().getLabel()));
        details.addAll(byCat.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> e.getKey() + " " + e.getValue() + " 份").toList());
        String docsText = active.isEmpty() ? "系统里还没有在用的受控文件，制度都还没有登记。" : "在用受控文件 " + active.size() + " 份。";
        String peopleText = people.isEmpty() ? "从业人员健康检查、上岗考核和培训计划没有发现问题。" : "从业人员健康和培训 " + people.size() + " 处要注意。";
        return new Evidence(11, active.isEmpty() || !people.isEmpty() || !annual.isEmpty() ? "WARN" : "INFO", docsText + peopleText + (annual.isEmpty() ? "" : "年度自查 " + annual.size() + " 处要注意。") + "各项制度的执行情况、注册备案产品档案是否齐全请人工核对。", details);
    }

    /** 上一次签批的年度自查（主体责任规定第二十条）：超过 12 个月没做新的、没报告法定代表人、没反馈部门、整改没验证。从没做过的不算（可能就是这一次）。 */
    private List<String> annualSelfCheck(LocalDate day) {
        GmpSelfCheck last = selfCheckRepo.findFirstByStatusAndApprovedAtLessThanOrderByApprovedAtDesc(com.cosmetic.scm.domain.SelfCheckStatus.APPROVED,
                day.plusDays(1).atStartOfDay()).orElse(null);
        if (last == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        LocalDate due = last.getApprovedAt().toLocalDate().plusMonths(12);
        if (due.isBefore(day)) {
            out.add("上次年度自查 " + last.getCheckNo() + " 是 " + last.getApprovedAt().toLocalDate() + " 签批的，超过 12 个月没有完成新的自查");
        }
        if (last.mustReport() && (last.getReceivedOn() == null || last.getReceivedOn().isAfter(day))) {
            out.add("上次年度自查 " + last.getCheckNo() + " 还没有报告法定代表人");
        }
        if (last.mustReport() && (last.getFeedbackOn() == null || last.getFeedbackOn().isAfter(day))) {
            out.add("上次年度自查 " + last.getCheckNo() + " 还没有反馈质量安全相关部门");
        }
        List<String> late = capas.findAllById(selfCheckItems.findByCheckIdOrderByItemNo(last.getId()).stream().map(GmpSelfCheckItem::getCapaId).filter(Objects::nonNull).toList())
                .stream().filter(x -> x.getStatus() != com.cosmetic.scm.domain.CapaStatus.VERIFIED && x.getDueDate().isBefore(day)).map(Capa::getCapaNo).toList();
        if (!late.isEmpty()) {
            out.add("上次年度自查 " + last.getCheckNo() + " 的整改过了期限还没验证：CAPA " + String.join("、", late));
        }
        return out;
    }

    /**
     * 第 12 项：期间内委托单里品牌供料的物料，要有期间结束时生效的质量标准（验收标准），受托厂确认收到了这一版（或更新的版本），
     * 原料登记了 INCI 名称（成分）。物料检验放行的批数照旧列出。
     */
    private Evidence suppliedMaterials(Ctx c) {
        Map<Long, Batch> byId = batchesOf(c.decisionsInPeriod());
        List<QualityDecision> material = c.decisionsInPeriod().stream().filter(d -> d.getStage() == QcStage.MATERIAL_QC).toList();
        long released = material.stream().filter(d -> d.getDecision() == Decision.RELEASED).count();
        long rejected = material.size() - released;
        long rm = material.stream().map(d -> byId.get(d.getBatchId())).filter(Objects::nonNull)
                .map(b -> c.items().get(b.getItemId())).filter(i -> i != null && i.getItemType() == ItemType.RM).count();
        int old = receiptStatusBatches(material, byId, null).size();
        String qc = "期间内物料检验放行 " + released + " 批、拒收 " + rejected + " 批（其中原料 " + rm + " 批）。"
                + (old == 0 ? "" : "其中 " + old + " 批采购来的在系统有来料验收记录以前放行，进货查验请对照纸质记录核对。");
        List<com.cosmetic.scm.oemsupply.SuppliedMaterials.Need> needs = com.cosmetic.scm.oemsupply.SuppliedMaterials.of(c.orders(), formulaLines, boms, bomLines);
        if (needs.isEmpty()) {
            return new Evidence(12, "INFO", "期间内的委托单没有品牌供料的物料，不向受托方提供物料的可判不适用。" + qc, List.of());
        }
        Set<Long> itemIds = needs.stream().map(com.cosmetic.scm.oemsupply.SuppliedMaterials.Need::itemId).collect(Collectors.toSet());
        Set<Long> factoryIds = needs.stream().map(com.cosmetic.scm.oemsupply.SuppliedMaterials.Need::factoryId).collect(Collectors.toSet());
        Map<Long, com.cosmetic.scm.quality.QualitySpec> required = com.cosmetic.scm.oemsupply.SuppliedMaterials.effectiveAt(qualitySpecs.findByItemIdIn(itemIds), c.end());
        Map<String, List<Integer>> acked = oemSpecAcks.findByFactoryIdInAndItemIdIn(factoryIds, itemIds).stream()
                .filter(a -> a.getCreatedAt().isBefore(c.end()))
                .collect(Collectors.groupingBy(a -> com.cosmetic.scm.oemsupply.SuppliedMaterials.key(a.getFactoryId(), a.getItemId()),
                        Collectors.mapping(com.cosmetic.scm.oemsupply.OemSpecAck::getSpecVersion, Collectors.toList())));
        List<String> problems = new ArrayList<>();
        Set<Long> noSpecReported = new java.util.HashSet<>();
        Set<Long> compositionReported = new java.util.HashSet<>();
        for (com.cosmetic.scm.oemsupply.SuppliedMaterials.Need n : needs) {
            Item i = c.items().get(n.itemId());
            Partner f = c.partners().get(n.factoryId());
            if (i == null || f == null) {
                continue;
            }
            com.cosmetic.scm.quality.QualitySpec spec = required.get(n.itemId());
            List<Integer> versions = acked.getOrDefault(com.cosmetic.scm.oemsupply.SuppliedMaterials.key(n.factoryId(), n.itemId()), List.of());
            com.cosmetic.scm.domain.rules.SupplySpecRule.State st = com.cosmetic.scm.domain.rules.SupplySpecRule.state(spec == null ? null : spec.getVersionNo(), versions);
            String orders = n.orders().stream().map(MfgOrder::getMoNo).limit(3).collect(Collectors.joining("、")) + (n.orders().size() > 3 ? " 等" : "");
            if (st == com.cosmetic.scm.domain.rules.SupplySpecRule.State.NO_SPEC) {
                if (noSpecReported.add(n.itemId())) {
                    problems.add(i.getName() + "：品牌供料（" + f.getName() + " " + orders + "），没有生效的质量标准，没有可提供的验收标准");
                }
            } else if (st.awaitingAck()) {
                problems.add(f.getName() + "：" + i.getName() + " 第 " + spec.getVersionNo() + " 版验收标准没有确认收到"
                        + (st == com.cosmetic.scm.domain.rules.SupplySpecRule.State.OUTDATED ? "（确认的是第 " + versions.stream().max(Integer::compare).orElse(0) + " 版）" : "")
                        + "，委托单 " + orders);
            }
            if (com.cosmetic.scm.domain.rules.SupplySpecRule.compositionMissing(i.getItemType() == ItemType.RM, i.getInci()) && compositionReported.add(n.itemId())) {
                problems.add(i.getName() + "：原料没有登记 INCI 名称，提供给受托方的原料成分不明确");
            }
        }
        problems.addAll(0, unsentResults(c));
        problems.addAll(0, supplierFileGaps(c));
        problems.addAll(0, unlistedSources(c, itemIds, material, byId));
        problems.addAll(0, keyMaterialGaps(c, itemIds, material, byId));
        // 第 1 点（按第三十条做进货查验）
        List<String> unchecked = receiptStatusBatches(material, byId, com.cosmetic.scm.domain.rules.ReceiptCheckRule.Status.MISSING);
        if (!unchecked.isEmpty()) {
            problems.add(0, unchecked.size() + " 批物料放行时没有来料验收记录：" + String.join("、", unchecked.stream().limit(5).toList()) + (unchecked.size() > 5 ? " 等" : ""));
        }
        String scope = "期间内委托生产用到品牌供料 " + itemIds.size() + " 种（" + factoryIds.size() + " 家受托厂）";
        if (problems.isEmpty()) {
            return new Evidence(12, "OK", scope + "，都有生效的质量标准，受托厂都确认收到了期间结束时的现行版本和已发料批次的验收结果，原料都登记了 INCI 名称。" + qc
                    + "这些物料都有签批过的合格供应商和生产企业，采购单都有合同依据，关键原料放行时都留了样。进货查验记录按放行时的结果核对；供应商审核的执行情况请对照审核记录核对。", List.of());
        }
        return new Evidence(12, "WARN", scope + "，" + problems.size() + " 处要注意。" + qc, limit(problems));
    }

    /**
     * 第 12 项第 1 点（按第二十八条建立合格物料供应商名录）：品牌供料的物料到期间结束时有没有签批过的来源，
     * 期间内检验放行的批次，放行当时来源在不在名录内（V88 以前的放行没有记录，不判断）。
     */
    private List<String> unlistedSources(Ctx c, Set<Long> itemIds, List<QualityDecision> material, Map<Long, Batch> byId) {
        List<String> out = new ArrayList<>();
        Set<Long> listed = approvedMaterials.findByItemIdInOrderById(itemIds).stream().filter(a -> a.listedAt(c.end()))
                .map(com.cosmetic.scm.approvedlist.ApprovedMaterial::getItemId).collect(Collectors.toSet());
        List<String> missing = itemIds.stream().filter(id -> !listed.contains(id)).map(c.items()::get).filter(Objects::nonNull).map(Item::getName).sorted().toList();
        if (!missing.isEmpty()) {
            out.add(missing.size() + " 种品牌供料没有列入合格物料供应商名录（供应商、质量要求、生产企业）："
                    + String.join("、", missing.stream().limit(5).toList()) + (missing.size() > 5 ? " 等" : ""));
        }
        List<String> batches = material.stream().filter(d -> d.getDecision() == Decision.RELEASED && d.getSourceStatus() != null
                        && !d.getSourceStatus().equals(com.cosmetic.scm.domain.rules.ApprovedSourceRule.State.LISTED.name()))
                .map(d -> byId.get(d.getBatchId())).filter(Objects::nonNull).map(Batch::getBatchNo).distinct().sorted().toList();
        if (!batches.isEmpty()) {
            out.add(batches.size() + " 批物料放行时，供应商或生产企业不在合格名录内：" + String.join("、", batches.stream().limit(5).toList()) + (batches.size() > 5 ? " 等" : ""));
        }
        return out;
    }

    /**
     * 第 12 项第 1 点（按第三十条第二款留样、第二十八条第二款明确关键原料供应商）：期间结束时关键原料目录里有没有品牌供料的原料，
     * 期间内放行的关键原料当时留了样没有，供关键原料的供应商标了没有。哪些是关键原料由质量部定，这里只看有没有定。
     */
    private List<String> keyMaterialGaps(Ctx c, Set<Long> itemIds, List<QualityDecision> material, Map<Long, Batch> byId) {
        List<String> out = new ArrayList<>();
        if (itemIds.stream().map(c.items()::get).noneMatch(i -> i != null && i.getItemType() == ItemType.RM)) {
            return out;
        }
        Set<Long> key = keyMaterials.findAllByOrderByIdDesc().stream().filter(k -> k.listedAt(c.end()))
                .map(com.cosmetic.scm.keymaterial.KeyMaterial::getItemId).collect(Collectors.toSet());
        if (key.isEmpty()) {
            out.add("还没有建立关键原料目录，请质量部门确定哪些是关键原料和留样要求");
            return out;
        }
        List<String> missing = material.stream().filter(d -> d.getDecision() == Decision.RELEASED
                        && com.cosmetic.scm.domain.rules.KeyMaterialRule.State.MISSING.name().equals(d.getSampleStatus()))
                .map(d -> byId.get(d.getBatchId())).filter(Objects::nonNull).map(Batch::getBatchNo).distinct().sorted().toList();
        if (!missing.isEmpty()) {
            out.add(missing.size() + " 批关键原料放行时没有留样：" + String.join("、", missing.stream().limit(5).toList()) + (missing.size() > 5 ? " 等" : ""));
        }
        List<String> unmarked = approvedMaterials.findByItemIdInOrderById(key).stream().filter(a -> a.listedAt(c.end()))
                .map(a -> c.partners().get(a.getSupplierId())).filter(p -> p != null && !p.isCriticalSupplier()).map(Partner::getName).distinct().sorted().toList();
        if (!unmarked.isEmpty()) {
            out.add(unmarked.size() + " 家供应商供关键原料，主数据里没有标为关键原料供应商：" + String.join("、", unmarked.stream().limit(5).toList()) + (unmarked.size() > 5 ? " 等" : ""));
        }
        return out;
    }

    /** 第 12 项第 1 点（按第二十八条第一款签采购合同、评价供应商）：期间内下的采购单当天有没有合同依据，期间结束时还没评估的供应商变化。 */
    private List<String> supplierFileGaps(Ctx c) {
        List<String> out = new ArrayList<>();
        List<com.cosmetic.scm.purchase.PurchaseOrder> placed = purchaseOrders.findByOrderDateBetweenAndStatusNotOrderById(c.from(), c.to(), com.cosmetic.scm.domain.PoStatus.CANCELLED);
        var signed = supplierFiles.signed(placed.stream().map(com.cosmetic.scm.purchase.PurchaseOrder::getSupplierId).collect(Collectors.toSet()));
        Map<Long, Long> uncovered = placed.stream()
                .filter(p -> com.cosmetic.scm.domain.rules.SupplierContractRule.gapOn(signed.getOrDefault(p.getSupplierId(), List.of()), p.getOrderDate()) != null)
                .collect(Collectors.groupingBy(com.cosmetic.scm.purchase.PurchaseOrder::getSupplierId, java.util.TreeMap::new, Collectors.counting()));
        if (!uncovered.isEmpty()) {
            out.add(uncovered.size() + " 家供应商的采购单，下单那天没有写明物料验收标准和双方质量责任的有效采购合同："
                    + uncovered.entrySet().stream().limit(5).map(e -> c.partners().get(e.getKey()).getName() + " " + e.getValue() + " 张").collect(Collectors.joining("、"))
                    + (uncovered.size() > 5 ? " 等" : ""));
        }
        for (com.cosmetic.scm.supplierfile.SupplierChange x : supplierChanges.findByFoundOnBetweenOrderByIdDesc(LocalDate.of(1000, 1, 1), c.to())) {
            if (x.getStatus() != com.cosmetic.scm.domain.SupplierChangeStatus.CANCELLED && (x.getAssessedAt() == null || !x.getAssessedAt().isBefore(c.end()))) {
                out.add(x.getChangeNo() + "：" + c.partners().get(x.getSupplierId()).getName() + " " + x.getFoundOn() + " 发现条件变化，期间结束时还没有评估");
            }
        }
        return out;
    }

    /** 期间内检验放行的采购批次里，放行当时验收情况是这一种的；status 为 null 取 V92 以前放行、没有存结果的。 */
    private static List<String> receiptStatusBatches(List<QualityDecision> material, Map<Long, Batch> byId, com.cosmetic.scm.domain.rules.ReceiptCheckRule.Status status) {
        String name = status == null ? null : status.name();
        return material.stream().filter(d -> d.getDecision() == Decision.RELEASED && Objects.equals(d.getReceiptStatus(), name))
                .map(d -> byId.get(d.getBatchId())).filter(b -> b != null && b.getSourceType() == com.cosmetic.scm.domain.SourceType.PO)
                .map(Batch::getBatchNo).distinct().sorted().toList();
    }

    // ---- 放行、合格证明、留样 ----

    /** 期间内上市放行的成品批次（按放行签批时间）。 */
    private List<Batch> releasedFgBatches(Ctx c) {
        Set<Long> ids = c.decisionsInPeriod().stream().filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.RELEASED)
                .map(QualityDecision::getBatchId).collect(Collectors.toSet());
        return batches.findAllById(ids).stream().sorted(Comparator.comparing(Batch::getBatchNo)).toList();
    }

    /** 第 12 项第 2 点：期间内的委托单用到的品牌供料批次，到期间结束时受托厂还没确认收到验收结果的，每家受托厂合成一条。 */
    private List<String> unsentResults(Ctx c) {
        List<com.cosmetic.scm.oemsupply.SuppliedBatches.Sent> sent = com.cosmetic.scm.oemsupply.SuppliedBatches.of(c.orders(), mfgIssues);
        if (sent.isEmpty()) {
            return List.of();
        }
        Set<String> acked = oemResultAcks.findByFactoryIdInAndBatchIdIn(
                        sent.stream().map(com.cosmetic.scm.oemsupply.SuppliedBatches.Sent::factoryId).collect(Collectors.toSet()),
                        sent.stream().map(com.cosmetic.scm.oemsupply.SuppliedBatches.Sent::batchId).collect(Collectors.toSet())).stream()
                .filter(a -> a.getCreatedAt().isBefore(c.end()))
                .map(a -> com.cosmetic.scm.oemsupply.SuppliedBatches.key(a.getFactoryId(), a.getBatchId())).collect(Collectors.toSet());
        Map<Long, List<Long>> missing = sent.stream()
                .filter(x -> !acked.contains(com.cosmetic.scm.oemsupply.SuppliedBatches.key(x.factoryId(), x.batchId())))
                .collect(Collectors.groupingBy(com.cosmetic.scm.oemsupply.SuppliedBatches.Sent::factoryId, java.util.TreeMap::new,
                        Collectors.mapping(com.cosmetic.scm.oemsupply.SuppliedBatches.Sent::batchId, Collectors.toList())));
        List<String> out = new ArrayList<>();
        missing.forEach((factoryId, ids) -> {
            String nos = batches.findAllById(ids.stream().limit(5).toList()).stream().map(Batch::getBatchNo).sorted().collect(Collectors.joining("、"));
            Partner f = c.partners().get(factoryId);
            out.add((f == null ? "#" + factoryId : f.getName()) + "：" + ids.size() + " 批品牌供料的验收结果没有确认收到（" + nos + (ids.size() > 5 ? " 等" : "") + "）");
        });
        return out;
    }

    private Evidence marketRelease(Ctx c, List<Batch> released) {
        List<String> problems = new ArrayList<>();
        // 期间内生产或委托做出来、现在已放行的成品，都要有上市放行签批（期初导入的不算）
        List<Batch> fgOut = batches.findBySourceTypeAndStatusAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(SourceType.MO, BatchStatus.RELEASED, c.start(), c.end())
                .stream().filter(b -> isFg(c, b)).toList();
        Set<Long> signed = fgOut.isEmpty() ? Set.of() : decisions.findByBatchIdIn(fgOut.stream().map(Batch::getId).toList()).stream()
                .filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.RELEASED).map(QualityDecision::getBatchId).collect(Collectors.toSet());
        fgOut.stream().filter(b -> !signed.contains(b.getId())).forEach(b -> problems.add(b.getBatchNo() + "：已放行，但没有上市放行签批记录"));
        // 委托生产的批次，放行时要有受托厂的出厂放行；负责人审核按放行时记下的核对结果判断，
        // 之后作废或补登任职记录不改变已放行批次的结论。没有记录的是系统能记录之前放行的，只提示人工核对。
        var reviews = OemQsoTerms.forBatches(released, mfgOrders, oemReports, oemQsos, oemQsoOfflines);
        Map<Long, String> recorded = new HashMap<>();
        c.decisionsInPeriod().stream().filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.RELEASED
                && d.getOemQsoStatus() != null).forEach(d -> recorded.put(d.getBatchId(), d.getOemQsoStatus()));
        List<String> unrecorded = new ArrayList<>();
        for (Batch b : released) {
            if (!reviews.containsKey(b.getId())) continue;
            if (!b.isOemReleased()) problems.add(b.getBatchNo() + "：委托生产，上市放行时没有受托厂的出厂放行");
            String status = recorded.get(b.getId());
            if (status == null) {
                unrecorded.add(b.getBatchNo() + "：放行时系统还没有记录受托厂负责人审核的核对结果，请对照受托厂记录人工核对");
            } else if (!OemQsoRule.Status.OK.name().equals(status)) {
                problems.add(b.getBatchNo() + "：放行时" + java.util.Arrays.stream(OemQsoRule.Status.values())
                        .filter(x -> x.name().equals(status)).map(OemQsoRule.Status::getLabel).findFirst().orElse(status));
            }
        }
        // 出厂检验项目同样按放行时记下的结果（V73 起）：之后补建标准不改变已放行批次的结论
        List<String> noFactoryRecord = new ArrayList<>();
        Map<Long, Batch> releasedById = released.stream().collect(Collectors.toMap(Batch::getId, b -> b));
        for (QualityDecision d : c.decisionsInPeriod()) {
            Batch b = releasedById.get(d.getBatchId());
            if (b == null || d.getStage() != QcStage.MARKET_RELEASE || d.getDecision() != Decision.RELEASED) continue;
            if (d.getFactoryTestStatus() == null) {
                // 期初导入时直接放行的批次在上线前就检验过，不列
                if (b.getSourceType() != SourceType.OPEN) noFactoryRecord.add(b.getBatchNo() + "：放行时系统还没有核对出厂检验项目，请对照检验报告人工核对");
            } else if (!FactoryTestRule.Status.OK.name().equals(d.getFactoryTestStatus())) {
                problems.add(b.getBatchNo() + "（" + name(c, b.getItemId()) + "）：放行时" + FactoryTestRule.Status.valueOf(d.getFactoryTestStatus()).getLabel());
            }
        }
        // 出厂检验报告文件按放行时选的（V91 起）
        List<String> noFileRecord = new ArrayList<>();
        for (QualityDecision d : c.decisionsInPeriod()) {
            Batch b = releasedById.get(d.getBatchId());
            if (b == null || !reviews.containsKey(b.getId()) || d.getStage() != QcStage.MARKET_RELEASE || d.getDecision() != Decision.RELEASED) continue;
            if (d.getReportFileCount() == null) {
                noFileRecord.add(b.getBatchNo() + "：放行时系统还没有要求选出厂检验报告文件，请人工核对报告在不在档");
            } else if (d.getReportFileCount() == 0) {
                problems.add(b.getBatchNo() + "（" + name(c, b.getItemId()) + "）：委托生产，放行时没有选出厂检验报告文件");
            }
        }
        Set<String> signers = c.decisionsInPeriod().stream().filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.RELEASED)
                .map(QualityDecision::getSignedByName).filter(Objects::nonNull).collect(Collectors.toCollection(java.util.TreeSet::new));
        if (!problems.isEmpty()) {
            List<String> details = new ArrayList<>(problems);
            details.addAll(unrecorded);
            details.addAll(noFactoryRecord);
            details.addAll(noFileRecord);
            return new Evidence(13, "WARN", problems.size() + " 项放行问题要注意。"
                    + (unrecorded.isEmpty() ? "" : unrecorded.size() + " 批没有负责人审核核对记录，请人工核对。")
                    + (noFactoryRecord.isEmpty() ? "" : noFactoryRecord.size() + " 批没有出厂检验项目核对记录，请人工核对。")
                    + (noFileRecord.isEmpty() ? "" : noFileRecord.size() + " 批没有报告文件记录，请人工核对。"), limit(details));
        }
        String summary = "期间内上市放行 " + released.size() + " 批，都有质量安全负责人签批" + (signers.isEmpty() ? "" : "（" + String.join("、", signers) + "）")
                + "，委托生产的都有受托厂出厂放行";
        if (!unrecorded.isEmpty() || !noFactoryRecord.isEmpty() || !noFileRecord.isEmpty()) {
            List<String> manual = new ArrayList<>(unrecorded);
            manual.addAll(noFactoryRecord);
            manual.addAll(noFileRecord);
            return new Evidence(13, "INFO", summary + "。"
                    + (unrecorded.isEmpty() ? "" : "其中 " + unrecorded.size() + " 批委托生产在系统记录受托厂负责人审核核对结果之前放行，请对照受托厂记录人工核对。")
                    + (noFactoryRecord.isEmpty() ? "" : "其中 " + noFactoryRecord.size() + " 批在系统核对出厂检验项目之前放行，请对照检验报告人工核对。")
                    + (noFileRecord.isEmpty() ? "" : "其中 " + noFileRecord.size() + " 批委托生产在系统要求选报告文件之前放行，请人工核对报告在不在档。"), limit(manual));
        }
        return new Evidence(13, "OK", summary + "，负责人审核声明与登记一致，检验都包括了标准标出的出厂检验项目，委托生产的都选了出厂检验报告文件。", List.of());
    }

    private Evidence certificates(Ctx c, List<Batch> released) {
        List<String> problems = new ArrayList<>();
        c.decisionsInPeriod().stream().filter(d -> d.getStage() == QcStage.MARKET_RELEASE && d.getDecision() == Decision.RELEASED)
                .filter(d -> d.getReportNo() == null || d.getReportNo().isBlank())
                .forEach(d -> problems.add("放行记录 " + d.getId() + "：没有出厂检验报告编号"));
        int missingReports = problems.size();
        Map<Long, String> products = released.stream().filter(b -> isFg(c, b))
                .collect(Collectors.toMap(Batch::getId, Batch::getBatchNo));
        if (!products.isEmpty()) {
            // 返工的成品，原来那批用的包材也要核对
            var upstream = com.cosmetic.scm.inventory.Lineage.upstream(genealogy, products.keySet());
            Map<Long, String> reworked = new HashMap<>(products);
            released.stream().filter(b -> products.containsKey(b.getId())).forEach(b -> com.cosmetic.scm.inventory.Lineage.reworkedFrom(b.getItemId(), upstream.get(b.getId()))
                    .forEach(id -> reworked.putIfAbsent(id, b.getBatchNo())));
            var gaps = genealogy.packagingGaps(List.copyOf(reworked.keySet()),
                    List.of(com.cosmetic.scm.domain.ArtworkStatus.APPROVED, com.cosmetic.scm.domain.ArtworkStatus.SUPERSEDED));
            for (var gap : gaps) {
                problems.add("成品批次 " + reworked.get(gap.getChildId()) + " 使用的包材批次 " + gap.getBatchNo()
                        + " 有现行设计稿，放行时无设计稿核对记录");
            }
        }
        int missingArtwork = problems.size() - missingReports;
        // 标签标注的生产企业按放行时记下的结果：之后补登设计稿不改变结论
        List<String> manual = new ArrayList<>();
        Map<Long, Batch> made = released.stream().filter(b -> isFg(c, b) && b.getSourceType() == SourceType.MO).collect(Collectors.toMap(Batch::getId, b -> b));
        int labelProblems = 0;
        for (QualityDecision d : c.decisionsInPeriod()) {
            Batch b = made.get(d.getBatchId());
            if (b == null || d.getStage() != QcStage.MARKET_RELEASE || d.getDecision() != Decision.RELEASED || LabelMakerRule.Status.OK.name().equals(d.getLabelStatus())) {
                continue;
            }
            String text = d.getLabelStatus() == null ? "放行时系统还没有核对标签上的生产企业" : LabelMakerRule.Status.valueOf(d.getLabelStatus()).getLabel();
            if (d.getLabelNote() != null) {
                manual.add(b.getBatchNo() + "：" + text + "，放行时人工核对：" + d.getLabelNote());
            } else if (LabelMakerRule.Status.CHANGED.name().equals(d.getLabelStatus()) || LabelMakerRule.Status.NOT_LABELLED.name().equals(d.getLabelStatus())) {
                labelProblems++;
                problems.add(b.getBatchNo() + "：放行时" + text + "，没有人工核对说明");
            } else {
                manual.add(b.getBatchNo() + "：" + text + "，请人工核对");
            }
        }
        List<String> details = new ArrayList<>(problems);
        details.addAll(manual);
        return new Evidence(14, !problems.isEmpty() ? "WARN" : manual.isEmpty() ? "OK" : "INFO", "期间内上市放行 " + products.size()
                + " 批，缺出厂检验报告编号 " + missingReports + " 条，缺包材设计稿核对记录 " + missingArtwork
                + " 处，标签生产企业有问题 " + labelProblems + " 批、要看人工核对的 " + manual.size() + " 批。标签其他内容按设计稿审核记录抽查。", limit(details));
    }

    /**
     * 第 15 项（GMP 第五十六条）：期间内留样都要有留样地点；用到的其他经营场所要在首次留样之日起 20 个工作日内报告（按期间结束时的情况，
     * 截止日按周一至周五估算）。列出期间内用到的地点、报告截止日在期间内或之后的地点，以及到期末还逾期没报告的地点。
     */
    private Evidence retainLocations(Ctx c) {
        List<RetainSample> inPeriod = retains.findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(c.start(), c.end());
        List<RetainSite> sites = retainSites.findAllByOrderByCodeAsc();
        String note = "截止日按周一至周五估算，未扣除法定节假日。";
        if (sites.isEmpty()) {
            List<String> locations = inPeriod.stream().map(RetainSample::getLocation).filter(Objects::nonNull).distinct().sorted().toList();
            return inPeriod.isEmpty()
                    ? new Evidence(15, "INFO", "期间内没有新的留样，系统里还没有登记留样地点（在“质量体系 → 留样地点”登记住所、主要经营场所或其他经营场所）。", List.of())
                    : new Evidence(15, "WARN", "期间内留样 " + inPeriod.size() + " 份，系统里还没有登记留样地点，地点是否符合要求、是否已按期报告无法核对。", limit(locations));
        }
        Map<Long, LocalDate> firstRetain = new HashMap<>();
        for (Object[] r : retains.siteUsage(com.cosmetic.scm.domain.RetainStatus.HELD)) {
            firstRetain.put((Long) r[0], ((LocalDateTime) r[1]).toLocalDate());
        }
        Map<Long, Long> usedInPeriod = inPeriod.stream().filter(r -> r.getSiteId() != null).collect(Collectors.groupingBy(RetainSample::getSiteId, Collectors.counting()));
        long noSite = inPeriod.stream().filter(r -> r.getSiteId() == null).count();
        LocalDate asOf = c.to().isBefore(c.today()) ? c.to() : c.today();
        List<String> problems = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        if (noSite > 0) {
            problems.add("期间内 " + noSite + " 份留样没有指定留样地点（在“留样台账”里指定）");
        }
        int used = 0;
        int pending = 0;
        for (RetainSite s : sites) {
            LocalDate first = com.cosmetic.scm.domain.rules.RetainSiteRule.earliest(s.getUsedSince(), firstRetain.get(s.getId()));
            if (first == null || first.isAfter(c.to())) {
                continue;
            }
            LocalDate deadline = com.cosmetic.scm.domain.rules.RetainSiteRule.deadline(s.getKind(), first);
            long n = usedInPeriod.getOrDefault(s.getId(), 0L);
            com.cosmetic.scm.domain.rules.RetainSiteRule.State st = com.cosmetic.scm.domain.rules.RetainSiteRule.state(s.getKind(), s.isSameLocality(), first, s.getReportDate(), asOf);
            // 期间内用过的、报告截止日在期间内或之后的、到期末还逾期没报告的、期间内才逾期补报的
            boolean relevant = n > 0 || (deadline != null && !deadline.isBefore(c.from())) || st == com.cosmetic.scm.domain.rules.RetainSiteRule.State.OVERDUE
                    || st == com.cosmetic.scm.domain.rules.RetainSiteRule.State.NOT_ALLOWED
                    || (st == com.cosmetic.scm.domain.rules.RetainSiteRule.State.REPORTED_LATE && c.in(s.getReportDate()));
            if (!relevant) {
                continue;
            }
            used++;
            pending += st == com.cosmetic.scm.domain.rules.RetainSiteRule.State.PENDING ? 1 : 0;
            String line = s.getName() + "（" + s.getKind().getLabel() + "，" + s.getAddress() + "）：" + (n > 0 ? "期间留样 " + n + " 份，" : "") + "首次留样 " + first
                    + (deadline == null ? "，不需要报告" : "，报告截止 " + deadline + "，" + st.getLabel()
                    + (s.getReportDate() != null && !s.getReportDate().isAfter(asOf) ? "（" + s.getReportDate() + " 报告" + s.getReportAuthority()
                    + (s.getReportRef() == null ? "" : "，回执 " + s.getReportRef()) + "）" : ""));
            (st.problem() ? problems : lines).add(line);
        }
        List<String> details = new ArrayList<>(problems);
        details.addAll(lines);
        if (!problems.isEmpty()) {
            return new Evidence(15, "WARN", problems.size() + " 处要注意。" + note, limit(details));
        }
        if (used == 0) {
            return new Evidence(15, "INFO", "期间内没有新的留样，也没有报告到期的留样地点。", List.of());
        }
        return new Evidence(15, "OK", "期间内留样用到 " + used + " 个地点，都是住所或主要经营场所，或其他经营场所已按期报告"
                + (pending > 0 ? "（" + pending + " 个其他经营场所期间结束时还没到报告截止日）" : "") + "。" + note, limit(details));
    }

    /** 第 16 项：放行的批次都有留样；留样定期观察、使用期限内异常的偏差（RetainObservationService.check）；留样区温湿度。 */
    private Evidence retainPerBatch(Ctx c, List<Batch> released, StorageData storage) {
        Set<Long> withSample = released.isEmpty() ? Set.of()
                : retains.findByBatchIdIn(released.stream().map(Batch::getId).toList()).stream().map(RetainSample::getBatchId).collect(Collectors.toSet());
        List<String> problems = released.stream().filter(b -> b.getSourceType() == SourceType.MO && !withSample.contains(b.getId()))
                .map(b -> b.getBatchNo() + "：上市放行了，没有留样记录").toList();
        StorageCheck sc = storageCheck(c, storage, true);
        RetainObservationService.Check oc = retainObservations.check(c.from(), c.to());
        List<String> details = new ArrayList<>(problems);
        details.addAll(oc.problems());
        details.addAll(sc.lines());
        details.addAll(oc.lines());
        String head = problems.isEmpty()
                ? "期间内上市放行的 " + released.size() + " 批都有留样记录，留样期限由系统按使用期限后 6 个月计算。"
                : problems.size() + " 批没有留样记录。";
        return new Evidence(16, problems.isEmpty() && !sc.warn() && !oc.warn() ? "OK" : "WARN", head + oc.summary() + sc.summary(), limit(details));
    }

    /** 第 17 项不计入的审计动作：只说明有人用过系统，不说明业务操作留了痕。以“导出”开头的另在查询里排除。 */
    static final List<String> NON_BUSINESS_AUDIT = List.of("登录", "登录失败", "登录锁定", "修改本人密码", "重置密码", "手工发送每日待办", com.cosmetic.scm.golive.ControlSettingsAudit.ACTION);

    private Evidence records(Ctx c) {
        var counts = auditLogs.businessDailyCounts(c.start(), c.end(), NON_BUSINESS_AUDIT);
        long logs = counts.stream().mapToLong(AuditRepository.DailyCount::getTotal).sum();
        Set<LocalDate> logged = counts.stream().map(AuditRepository.DailyCount::getLogDate).collect(Collectors.toSet());
        List<LocalDate> days = auditLogs.businessDays(c.start(), c.end());
        List<String> gaps = days.stream().filter(day -> !logged.contains(day)).sorted()
                .map(day -> day + "：有业务单据但没有审计日志").toList();
        var checks = recordChecks.asOf(c.to());
        boolean ok = gaps.isEmpty() && checks.review().ok() && checks.drill().ok();
        return new Evidence(17, ok ? "OK" : "WARN", "期间内业务审计日志 " + logs + " 条（不含登录、改密、导出），检验放行和上市放行电子签批 "
                + c.decisionsInPeriod().size() + " 次。有业务单据的 " + days.size() + " 天中，审计日志断档 "
                + gaps.size() + " 天。截至 " + c.to() + "，" + checks.review().detail() + checks.drill().detail(), gaps);
    }

    // ---- 销售、贮存、退货、投诉、不良反应、召回 ----

    private Evidence salesRecords(Ctx c) {
        var r = salesRecordService.records(c.from(), c.to());
        if (r.orders() == 0) {
            return new Evidence(19, "INFO", "期间内没有销售出库。", List.of());
        }
        if (r.incompleteRows() == 0) {
            return new Evidence(19, "OK", "期间内销售出库 " + r.orders() + " 单、" + r.rows().size() + " 行，产品名称、注册证或备案编号、限期使用日期、净含量、数量、"
                    + "销售日期、价格和购买者名称、地址、联系方式都有记录（出库时记下，见“销售出库 → 产品销售记录”）。", List.of());
        }
        List<String> details = new ArrayList<>(r.gapSummary());
        r.rows().stream().filter(x -> !x.complete()).limit(10)
                .forEach(x -> details.add(x.soNo() + " " + x.itemName() + " " + (x.batchNo() == null ? "" : x.batchNo() + " ") + "：" + String.join("、", x.gaps())));
        return new Evidence(19, "WARN", "期间内销售出库 " + r.orders() + " 单，" + r.incompleteRows() + " 行销售记录不全。", limit(details));
    }

    private Evidence expiredStock(Ctx c, StorageData storage) {
        List<Stock> on = stocks.findByQtyGreaterThan(BigDecimal.ZERO);
        Map<Long, Batch> byId = batches.findAllById(on.stream().map(Stock::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, BigDecimal> qty = new HashMap<>();
        on.forEach(s -> qty.merge(s.getBatchId(), s.getQty(), BigDecimal::add));
        List<String> problems = byId.values().stream().filter(b -> isFg(c, b) && b.getExpDate() != null && b.getExpDate().isBefore(c.today())
                        && b.getStatus() != BatchStatus.REJECTED)
                .sorted(Comparator.comparing(Batch::getExpDate))
                .map(b -> b.getBatchNo() + "：已于 " + b.getExpDate() + " 过期，还有 " + qty.get(b.getId()).stripTrailingZeros().toPlainString() + " 在库").toList();
        StorageCheck sc = storageCheck(c, storage, false);
        StorageCheck tc = transportCheck(c);
        List<String> details = new ArrayList<>(problems);
        com.cosmetic.scm.storage.StockCheckFacts.Check kc = stockChecks.check(c.from(), c.to(), time.today());
        details.addAll(kc.details());
        details.addAll(tc.lines());
        details.addAll(sc.lines());
        String head = problems.isEmpty() ? "没有过期的成品还在库。" : problems.size() + " 批过期成品还在库，没有处理。";
        return new Evidence(20, problems.isEmpty() && !kc.warn() && !sc.warn() && !tc.warn() ? "OK" : "WARN", head + kc.summary() + sc.summary() + tc.summary(), limit(details));
    }

    /**
     * 第 20 项的运输部分：设了运输条件的成品，期间内销售出库、委托生产完工入库的要有运输记录（登记期限内的不算缺），
     * 不符合条件的运输记录生成的偏差要关闭。没有给成品设运输条件的，运输条件请人工核对。
     */
    private StorageCheck transportCheck(Ctx c) {
        List<com.cosmetic.scm.transport.TransportReq> active = transportReqs.findByActiveTrue();
        List<com.cosmetic.scm.transport.TransportRecord> recs = transportRecords.findByShippedAtGreaterThanEqualAndShippedAtLessThanOrderByShippedAtAscIdAsc(c.start(), c.end())
                .stream().filter(r -> !r.isVoided()).toList();
        List<com.cosmetic.scm.transport.TransportRecord> bad = recs.stream().filter(r -> !r.isConforming()).toList();
        Map<Long, Deviation> devs = bad.isEmpty() ? Map.of()
                : deviationRepo.findAllById(bad.stream().map(com.cosmetic.scm.transport.TransportRecord::getDeviationId).filter(Objects::nonNull).toList()).stream()
                        .collect(Collectors.toMap(Deviation::getId, Function.identity()));
        List<String> lines = new ArrayList<>();
        int openDevs = 0;
        for (com.cosmetic.scm.transport.TransportRecord r : bad) {
            Deviation d = r.getDeviationId() == null ? null : devs.get(r.getDeviationId());
            boolean open = d != null && d.getStatus() == CaseStatus.OPEN;
            openDevs += open ? 1 : 0;
            lines.add(r.getRecordNo() + "（" + r.getDirection().getLabel() + "，" + r.getShippedAt().toLocalDate() + " 发运）：" + r.getProblem()
                    + (d == null ? "" : "，偏差 " + d.getDeviationNo() + (open ? " 未关闭" : " 已关闭")));
        }
        String badText = bad.isEmpty() ? "" : "，不符合 " + bad.size() + " 条" + (openDevs > 0 ? "，其中 " + openDevs + " 条的偏差还没关闭" : "，偏差都已关闭");
        if (active.isEmpty()) {
            return new StorageCheck(openDevs > 0, "成品还没有设运输条件（“贮存和运输 → 运输”）" + (recs.isEmpty() ? "" : "，期间内运输记录 " + recs.size() + " 条" + badText)
                    + "，运输条件是否符合产品标签的要求请人工核对。", lines);
        }
        LocalDate cutoff = c.today().minusDays(transportGraceDays);
        LocalDate missTo = c.to().isBefore(cutoff) ? c.to() : cutoff;
        long requiredSo = transportDocs.countRequiredSos(c.from(), c.to());
        long missingSo = 0;
        if (!missTo.isBefore(c.from())) {
            Map<Long, com.cosmetic.scm.master.Warehouse> whs = lookup.warehouseMap();
            for (Object[] g : transportDocs.missingSoGroups(c.from(), missTo, com.cosmetic.scm.domain.TransportDocType.SO)) {
                long n = ((Number) g[2]).longValue();
                missingSo += n;
                com.cosmetic.scm.master.Warehouse w = g[0] == null ? null : whs.get((Long) g[0]);
                lines.add(g[1] + " " + (w == null ? "" : w.getName() + " ") + "出库的 " + n + " 张单据有设了运输条件的成品，没有运输记录");
            }
        }
        Map<Long, com.cosmetic.scm.transport.TransportReq> byItem = active.stream()
                .collect(Collectors.toMap(com.cosmetic.scm.transport.TransportReq::getItemId, Function.identity()));
        List<MoOutput> outs = transportDocs.requiredOemOutputs(c.start(), c.end(), MoType.OEM);
        Map<Long, MfgOrder> outMos = mfgOrders.findAllById(outs.stream().map(MoOutput::getMoId).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, m -> m));
        List<MoOutput> requiredMo = outs.stream()
                .filter(o -> !byItem.get(outMos.get(o.getMoId()).getFgItemId()).getEffectiveFrom().isAfter(o.getCreatedAt().toLocalDate())).toList();
        Set<Long> recordedMo = requiredMo.isEmpty() ? Set.of()
                : transportDocs.findByDocTypeAndDocIdInAndDupKeyIsNotNull(com.cosmetic.scm.domain.TransportDocType.MO, requiredMo.stream().map(MoOutput::getId).toList())
                        .stream().map(com.cosmetic.scm.transport.TransportDoc::getDocId).collect(Collectors.toSet());
        List<MoOutput> missingMo = requiredMo.stream().filter(o -> !recordedMo.contains(o.getId()) && !o.getCreatedAt().toLocalDate().isAfter(cutoff)).toList();
        missingMo.forEach(o -> {
            MfgOrder m = outMos.get(o.getMoId());
            Partner p = c.partners().get(m.getFactoryId());
            lines.add(m.getMoNo() + (o.getSeqNo() > 1 ? " 第 " + o.getSeqNo() + " 批" : "") + " " + name(c, m.getFgItemId()) + "（" + (p == null ? "" : p.getName()) + "）"
                    + o.getCreatedAt().toLocalDate() + " 完工入库，没有到仓运输记录");
        });
        long missing = missingSo + missingMo.size();
        String summary = "设了运输条件的成品 " + active.size() + " 个，期间内要登记运输的销售出库 " + requiredSo + " 单、受托厂成品到仓 " + requiredMo.size() + " 批"
                + (missing > 0 ? "，" + missing + " 单超过 " + transportGraceDays + " 天没有运输记录" : requiredSo + requiredMo.size() > 0 ? "，都有运输记录" : "")
                + "；运输记录 " + recs.size() + " 条" + (bad.isEmpty() ? recs.isEmpty() ? "" : "，都符合运输条件" : badText) + "（见“贮存和运输 → 运输”）。";
        return new StorageCheck(missing > 0 || openDevs > 0, summary, lines);
    }

    // ---- 贮存区域温湿度（第 16 项看留样区，第 20 项看其余区域） ----

    /** 期间内的按日统计（区域 → 日期 → {记录数, 超限数}）、和期间有交集的超限、它们的偏差。都是按期间或分组查的。 */
    private record StorageData(List<com.cosmetic.scm.storage.StorageArea> areas, Map<Long, Map<LocalDate, long[]>> days,
                               List<com.cosmetic.scm.storage.EnvExcursion> excursions, Map<Long, Deviation> deviations) {
    }

    private record StorageCheck(boolean warn, String summary, List<String> lines) {
    }

    private StorageData storageData(Ctx c) {
        List<com.cosmetic.scm.storage.StorageArea> areas = storageAreas.findAllByOrderByCodeAsc();
        if (areas.isEmpty()) {
            return new StorageData(List.of(), Map.of(), List.of(), Map.of());
        }
        Map<Long, Map<LocalDate, long[]>> days = new HashMap<>();
        for (Object[] r : envRecords.dayStats(c.from(), c.to())) {
            days.computeIfAbsent((Long) r[0], k -> new HashMap<>()).put((LocalDate) r[1],
                    new long[] {((Number) r[2]).longValue(), r[3] == null ? 0 : ((Number) r[3]).longValue()});
        }
        List<com.cosmetic.scm.storage.EnvExcursion> excs = envExcursions.findByVoidedFalseAndStartedAtLessThanAndLastAtGreaterThanEqual(c.end(), c.start());
        Map<Long, Deviation> devs = excs.isEmpty() ? Map.of()
                : deviationRepo.findAllById(excs.stream().map(com.cosmetic.scm.storage.EnvExcursion::getDeviationId).filter(Objects::nonNull).distinct().toList())
                        .stream().collect(Collectors.toMap(Deviation::getId, Function.identity()));
        return new StorageData(areas, days, excs, devs);
    }

    /**
     * 每个区域：期间内的记录数、超限数；要求每天记录的（启用中）列出漏记的日子（从开始记录日期起，到昨天为止）；
     * 超限的偏差还没关闭算要注意，关闭了算已处理。没有登记区域时不判要注意，提示现场核对。
     */
    private StorageCheck storageCheck(Ctx c, StorageData sd, boolean retain) {
        List<com.cosmetic.scm.storage.StorageArea> mine = sd.areas().stream()
                .filter(a -> (a.getKind() == com.cosmetic.scm.domain.StorageAreaKind.RETAIN) == retain)
                .filter(a -> a.isActive() || sd.days().containsKey(a.getId())).toList();
        String what = retain ? "留样区域" : "仓储区域";
        if (mine.isEmpty()) {
            return new StorageCheck(false, retain ? "留样区域还没有在“贮存环境”登记温湿度范围和记录，留样区域和贮存条件请现场核对。"
                    : "仓库还没有在“贮存环境”登记温湿度范围和记录，贮存条件请现场核对。", List.of());
        }
        LocalDate lastFull = c.to().isBefore(c.today()) ? c.to() : c.today().minusDays(1);
        List<String> lines = new ArrayList<>();
        int gapAreas = 0;
        int openDevs = 0;
        int excCount = 0;
        for (com.cosmetic.scm.storage.StorageArea a : mine) {
            Map<LocalDate, long[]> byDay = sd.days().getOrDefault(a.getId(), Map.of());
            long total = byDay.values().stream().mapToLong(x -> x[0]).sum();
            long out = byDay.values().stream().mapToLong(x -> x[1]).sum();
            List<String> parts = new ArrayList<>();
            parts.add("范围 " + a.limits().text());
            parts.add("期间记录 " + total + " 条" + (out > 0 ? "，超限 " + out + " 条" : ""));
            List<com.cosmetic.scm.storage.EnvExcursion> excs = sd.excursions().stream().filter(e -> e.getAreaId().equals(a.getId())).toList();
            excCount += excs.size();
            List<String> pending = new ArrayList<>();
            for (com.cosmetic.scm.storage.EnvExcursion e : excs) {
                Deviation d = e.getDeviationId() == null ? null : sd.deviations().get(e.getDeviationId());
                if (d != null && d.getStatus() == CaseStatus.OPEN) {
                    pending.add(e.getExcursionNo() + "（偏差 " + d.getDeviationNo() + " 未关闭）");
                }
            }
            if (!excs.isEmpty()) {
                parts.add("超限 " + excs.size() + " 次" + (pending.isEmpty() ? "，偏差都已关闭" : "：" + String.join("、", pending)));
            }
            openDevs += pending.size();
            if (a.isActive() && a.isDailyRequired()) {
                LocalDate start = a.getMonitorFrom().isAfter(c.from()) ? a.getMonitorFrom() : c.from();
                List<LocalDate> missing = com.cosmetic.scm.domain.rules.StorageCondition.missingDays(start, lastFull, byDay.keySet());
                if (!missing.isEmpty()) {
                    gapAreas++;
                    parts.add("漏记 " + missing.size() + " 天：" + com.cosmetic.scm.domain.rules.StorageCondition.daysText(missing, 5));
                }
            }
            lines.add(a.getName() + "（" + a.getCode() + "）：" + String.join("；", parts));
        }
        boolean warn = gapAreas > 0 || openDevs > 0;
        String summary = warn
                ? mine.size() + " 个" + what + "里，" + (gapAreas > 0 ? gapAreas + " 个有漏记" : "") + (gapAreas > 0 && openDevs > 0 ? "，" : "")
                        + (openDevs > 0 ? openDevs + " 次超限的偏差还没关闭" : "") + "（见“贮存环境”）。"
                : mine.size() + " 个" + what + "的温湿度记录没有漏记" + (excCount > 0 ? "，期间超限 " + excCount + " 次，偏差都已关闭" : "，期间没有超限") + "。";
        return new StorageCheck(warn, summary, lines);
    }

    private Evidence salesReturns(Ctx c) {
        List<SalesReturn> orders = returns.findByReturnDateBetween(c.from(), c.to());
        List<String> problems = new ArrayList<>();
        List<Long> ids = orders.stream().map(SalesReturn::getId).toList();
        List<SalesReturnLine> lines = ids.isEmpty() ? List.of() : returnLines.findByReturnIdIn(ids);
        Map<Long, List<SalesReturnLine>> byOrder = lines.stream().collect(Collectors.groupingBy(SalesReturnLine::getReturnId));
        Map<Long, Batch> byBatch = batches.findAllById(lines.stream().map(SalesReturnLine::getBatchId)
                .filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        int missing = 0;
        int incomplete = 0;
        int overdue = 0;
        for (SalesReturn order : orders) {
            Partner customer = c.partners().get(order.getCustomerId());
            List<SalesReturnLine> details = byOrder.getOrDefault(order.getId(), List.of());
            boolean noReason = order.getReason() == null || order.getReason().isBlank();
            if (noReason) {
                missing++;
                if (details.isEmpty()) problems.add(order.getReturnNo() + "：缺退货原因");
            }
            boolean pastDue = order.getReturnDate().plusDays(dispositionOverdueDays).isBefore(c.today());
            for (SalesReturnLine line : details) {
                List<String> gaps = returnGaps(customer, c.items().get(line.getItemId()), byBatch.get(line.getBatchId()), line, noReason);
                String ref = order.getReturnNo() + "：退货行 " + line.getId();
                if (!gaps.isEmpty()) {
                    incomplete++;
                    problems.add(ref + "，缺" + String.join("、", gaps));
                }
                if (pastDue && line.getDisposition() == ReturnDisposition.PENDING) {
                    overdue++;
                    problems.add(ref + "，" + order.getReturnDate() + " 退货，超过 " + dispositionOverdueDays + " 天还没处置");
                }
            }
        }
        return new Evidence(21, problems.isEmpty() ? "OK" : "WARN", "期间内退货 " + orders.size()
                + " 单，缺退货原因 " + missing + " 单，逾期未处置 " + overdue + " 行，缺必填信息 " + incomplete + " 行。", limit(problems));
    }

    private static List<String> returnGaps(Partner customer, Item item, Batch batch, SalesReturnLine line, boolean noReason) {
        String net = ReturnRecords.netContent(line, item);
        List<String> gaps = new ArrayList<>();
        if (customer == null || customer.getName() == null || customer.getName().isBlank()) gaps.add("退货单位");
        if (item == null || item.getName() == null || item.getName().isBlank()) gaps.add("产品名称");
        if (net == null || net.isBlank()) gaps.add("净含量");
        if (batch == null || batch.getExpDate() == null) gaps.add("限期使用日期");
        if (line.getQty() == null || line.getQty().signum() <= 0) gaps.add("数量");
        if (noReason) gaps.add("退货原因");
        return gaps;
    }

    /**
     * 第 22 项：指定的处理人，期间内投诉的调查、评价和是否拖太久。没有调查记录就关闭的只会是 V72 以前的，请人工核对当时的记录，不算问题。
     */
    private Evidence complaintsCheck(Ctx c, List<Complaint> cs, List<com.cosmetic.scm.complaint.VigilanceStaff> handlers) {
        List<String> problems = new ArrayList<>();
        if (handlers.isEmpty()) {
            problems.add("没有指定投诉处理人员");
        }
        cs.stream().filter(x -> x.getStatus() == CaseStatus.OPEN && x.getReceivedDate().plusDays(COMPLAINT_OPEN_DAYS).isBefore(c.today()))
                .forEach(x -> problems.add(x.getComplaintNo() + "：" + x.getReceivedDate() + " 收到，超过 " + COMPLAINT_OPEN_DAYS + " 天还没关闭"));
        List<String> details = new ArrayList<>(problems);
        handlers.forEach(h -> details.add("投诉处理人员 " + h.getPersonName() + "，" + h.getStartedOn() + " 起"));
        long legacy = cs.stream().filter(x -> x.getStatus() == CaseStatus.CLOSED && x.getInvestigatedAt() == null).count();
        if (legacy > 0) {
            details.add(legacy + " 件关闭时系统还没有调查和评价记录，请人工核对当时的记录");
        }
        long related = cs.stream().filter(x -> x.getRelation() == com.cosmetic.scm.domain.CauseRelation.RELATED).count();
        String summary = "期间内投诉 " + cs.size() + " 件，质量部门评价和产品质量有关的 " + related + " 件";
        return problems.isEmpty()
                ? new Evidence(22, "OK", summary + "，没有超过 " + COMPLAINT_OPEN_DAYS + " 天还没处理完的。处理人员的知识和人数是否够用请人工核对。", limit(details))
                : new Evidence(22, "WARN", summary + "，" + problems.size() + " 处要注意。", limit(details));
    }

    /**
     * 第 23 项：监测部门和人员，上报时限，监测记录是否完整，严重和较大社会影响的自查报告（《化妆品不良反应监测管理办法》第十三、二十三、二十四、二十六条）。
     */
    private Evidence adverse(List<Complaint> cs, List<com.cosmetic.scm.complaint.VigilanceStaff> monitors, LocalDate asOf) {
        List<Complaint> ad = cs.stream().filter(x -> x.getCategory() == ComplaintCategory.ADVERSE).toList();
        List<String> problems = new ArrayList<>();
        if (departments.findByActiveTrueOrderByNameAsc().stream().noneMatch(d -> OrgService.parseFunctions(d.getFunctions()).contains(com.cosmetic.scm.domain.OrgFunction.ADVERSE))) {
            problems.add("没有负责投诉和不良反应监测的部门（在“组织机构”里登记）");
        }
        if (monitors.isEmpty()) {
            problems.add("没有指定不良反应监测人员");
        }
        int pending = 0;
        int late = 0;
        for (Complaint x : ad) {
            LocalDate due = com.cosmetic.scm.complaint.ComplaintService.reportDeadline(x);
            if (x.getReportedDate() == null) {
                pending++;
                problems.add(x.getComplaintNo() + "：" + x.getReceivedDate() + " 收到，还没上报，截止日 " + due);
            } else if (x.getReportedDate().isAfter(due)) {
                late++;
                problems.add(x.getComplaintNo() + "：迟报，截止日 " + due + "，上报日期 " + x.getReportedDate());
            }
        }
        Map<Long, CauseCheck> checks = causeChecks.findAllById(ad.stream().map(Complaint::getCauseCheckId).filter(java.util.Objects::nonNull).distinct().toList())
                .stream().filter(k -> k.getStatus() != com.cosmetic.scm.domain.CauseCheckStatus.CANCELLED).collect(Collectors.toMap(CauseCheck::getId, k -> k));
        for (Complaint x : ad) {
            List<String> missing = com.cosmetic.scm.complaint.ComplaintChecks.missingRecord(x);
            if (!missing.isEmpty()) {
                problems.add(x.getComplaintNo() + "：监测记录缺" + String.join("、", missing));
            }
            if (com.cosmetic.scm.complaint.ComplaintChecks.needsCauseCheck(x)) {
                LocalDate due = com.cosmetic.scm.complaint.ComplaintChecks.analysisDeadline(x);
                CauseCheck k = x.getCauseCheckId() == null ? null : checks.get(x.getCauseCheckId());
                if (k == null) {
                    problems.add(x.getComplaintNo() + "：" + x.getSeverity().getLabel() + "，还没有启动自查，自查报告截止日 " + due);
                } else if ((k.getAuthorityOn() == null ? asOf : k.getAuthorityOn()).isAfter(due)) {
                    problems.add(x.getComplaintNo() + "：自查报告 " + k.getCheckNo() + (k.getAuthorityOn() == null ? " 逾期没有报送" : " " + k.getAuthorityOn() + " 报送，晚于截止日") + "，截止日 " + due);
                }
            }
        }
        List<String> details = new ArrayList<>(problems);
        monitors.forEach(m -> details.add("不良反应监测人员 " + m.getPersonName() + "，" + m.getStartedOn() + " 起"));
        String summary = "期间内不良反应 " + ad.size() + " 件，";
        return problems.isEmpty()
                ? new Evidence(23, "OK", summary + "均按时上报，监测记录完整。监测机构和人员是否和产品品种、数量相适应请人工核对。", limit(details))
                : new Evidence(23, "WARN", summary + pending + " 件还没上报，迟报 " + late + " 件，共 " + problems.size() + " 处要注意。", limit(details));
    }

    /**
     * 第 24 项：期间内的召回和没关闭的召回；召回演练看期间结束前 scm.recall.drill-interval-months 个月内（至少覆盖整个期间）发起、
     * 已审核的演练，有过出库却没有的要注意，最近一次没达标、CAPA 还没验证的也要注意。
     */
    private Evidence recallCheck(Ctx c) {
        long inPeriod = recalls.countByOpenedAtGreaterThanEqualAndOpenedAtLessThan(c.start(), c.end());
        List<String> problems = new ArrayList<>(recalls.findByStatus(CaseStatus.OPEN).stream()
                .filter(r -> r.getOpenedAt().isBefore(c.end()))
                .map(r -> r.getRecallNo() + "：" + r.getOpenedAt().toLocalDate() + " 发起，还没关闭").toList());
        long openRecalls = problems.size();
        // 因产品质量问题的召回要向所在地省级药品监督管理部门报告召回和处理情况（GMP 第六十三条第三款），按期间结束那天登记了的算
        List<com.cosmetic.scm.recall.Recall> quality = recalls.findRelevant(c.start(), c.end()).stream()
                .filter(com.cosmetic.scm.recall.Recall::isQualityIssue).toList();
        Map<Long, List<com.cosmetic.scm.recall.RecallReport>> reportsOf = quality.isEmpty() ? Map.of()
                : recallReports.findByRecallIdInOrderByReportDateAscIdAsc(quality.stream().map(com.cosmetic.scm.recall.Recall::getId).toList()).stream()
                        .filter(x -> !x.getReportDate().isAfter(c.to()))
                        .collect(Collectors.groupingBy(com.cosmetic.scm.recall.RecallReport::getRecallId));
        List<String> reportLines = new ArrayList<>();
        for (com.cosmetic.scm.recall.Recall r : quality) {
            List<com.cosmetic.scm.recall.RecallReport> rs = reportsOf.getOrDefault(r.getId(), List.of());
            boolean closedByEnd = r.getClosedAt() != null && r.getClosedAt().isBefore(c.end());
            if (rs.isEmpty()) {
                problems.add(r.getRecallNo() + "：因产品质量问题召回，期间结束时还没登记向所在地省级药品监督管理部门的报告");
            } else if (closedByEnd && rs.stream().noneMatch(x -> x.getKind() == com.cosmetic.scm.domain.RecallReportKind.SUMMARY)) {
                problems.add(r.getRecallNo() + "：" + r.getClosedAt().toLocalDate() + " 关闭，还没登记召回总结报告（召回和处理情况）");
            }
            if (!rs.isEmpty()) {
                reportLines.add(r.getRecallNo() + " 向监管部门报告：" + rs.stream().map(x -> x.getKind().getLabel() + " " + x.getReportDate() + " " + x.getAuthority())
                        .collect(Collectors.joining("；")));
            }
        }
        // 召回停止生产：受托厂要确认收到停产通知（按现在的情况）
        List<com.cosmetic.scm.recall.RecallService.PendingAck> acks = com.cosmetic.scm.recall.RecallService.pendingAcks(recalls, recallStopAcks, mfgOrders,
                c.items(), c.partners());
        acks.forEach(a -> problems.add(a.order().getMoNo() + "：" + a.factoryName() + " 还没确认召回 " + a.recall().getRecallNo() + " 的停产通知"));
        LocalDate windowFrom = c.to().plusDays(1).minusMonths(drillIntervalMonths);
        if (c.from().isBefore(windowFrom)) {
            windowFrom = c.from();
        }
        List<com.cosmetic.scm.recall.RecallDrill> ds = recallDrills.findByStatusInAndStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtAsc(
                List.of(com.cosmetic.scm.domain.DrillStatus.SUBMITTED, com.cosmetic.scm.domain.DrillStatus.REVIEWED), windowFrom.atStartOfDay(), c.end());
        ds = ds.stream().filter(d -> d.getSubmittedAt() != null && d.getSubmittedAt().isBefore(c.end()))
                .sorted(Comparator.comparing(com.cosmetic.scm.recall.RecallDrill::getStartedAt)
                        .thenComparing(com.cosmetic.scm.recall.RecallDrill::getId)).toList();
        List<com.cosmetic.scm.recall.RecallDrill> reviewed = ds.stream()
                .filter(d -> d.getReviewedAt() != null && d.getReviewedAt().isBefore(c.end())).toList();
        long pending = ds.size() - reviewed.size();
        Map<Long, Batch> bm = ds.isEmpty() ? Map.of() : batches.findAllById(ds.stream().map(com.cosmetic.scm.recall.RecallDrill::getBatchId).distinct().toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Capa> cm = ds.isEmpty() ? Map.of() : capas.findAllById(ds.stream().map(com.cosmetic.scm.recall.RecallDrill::getCapaId).filter(Objects::nonNull)
                .distinct().toList()).stream().collect(Collectors.toMap(Capa::getId, Function.identity()));
        boolean shipped = soAllocations.hasShipmentThrough(c.to());
        String window = windowFrom + " 至 " + c.to();
        if (shipped && reviewed.isEmpty()) {
            problems.add(window + " 没有审核过的召回演练" + (pending > 0 ? "（" + pending + " 份待审核）" : ""));
        }
        if (!reviewed.isEmpty()) {
            com.cosmetic.scm.recall.RecallDrill last = reviewed.get(reviewed.size() - 1);
            Capa x = last.getCapaId() == null ? null : cm.get(last.getCapaId());
            if (!Boolean.TRUE.equals(last.getMet()) && (x == null || x.getStatus() != com.cosmetic.scm.domain.CapaStatus.VERIFIED)) {
                problems.add("最近一次召回演练 " + last.getDrillNo() + " 没达标" + (x == null ? "" : "，CAPA " + x.getCapaNo() + " " + x.getStatus().getLabel()));
            }
        }
        List<String> details = new ArrayList<>(problems);
        details.addAll(reportLines);
        ds.stream().sorted(Comparator.comparing(com.cosmetic.scm.recall.RecallDrill::getStartedAt).reversed()).forEach(d -> {
            Batch b = bm.get(d.getBatchId());
            Capa x = d.getCapaId() == null ? null : cm.get(d.getCapaId());
            details.add(d.getDrillNo() + " " + d.getStartedAt().toLocalDate() + " 批号 " + (b == null ? d.getBatchId() : b.getBatchNo()) + "："
                    + (Boolean.TRUE.equals(d.getMet()) ? "达标" : "没达标") + "，用时 " + (d.getElapsedMinutes() == null ? "—"
                    : com.cosmetic.scm.domain.rules.RecallDrillRule.hours(d.getElapsedMinutes())) + " 小时（目标 " + d.getTargetHours() + " 小时）"
                    + (d.getLocatedPct() == null ? "" : "，在外数量定位 " + d.getLocatedPct().stripTrailingZeros().toPlainString() + "%")
                    + (x == null ? "" : "，CAPA " + x.getCapaNo() + " " + x.getStatus().getLabel())
                    + ((d.getReviewedAt() == null || !d.getReviewedAt().isBefore(c.end())) ? "（待审核）" : ""));
        });
        String recallText = "期间内召回 " + inPeriod + " 次" + (openRecalls == 0 ? "，没有未关闭的召回" : "，" + openRecalls + " 次还没关闭")
                + (quality.isEmpty() ? "。" : "；因产品质量问题的召回 " + quality.size() + " 次，向监管部门报告见明细。");
        String drillText = reviewed.isEmpty()
                ? (shipped ? window + " 没有审核过的召回演练。" : "还没有成品出库，召回演练可在出货后做。")
                : window + " 审核过的召回演练 " + reviewed.size() + " 次，最近一次 " + reviewed.get(reviewed.size() - 1).getStartedAt().toLocalDate() + "。";
        String level = !problems.isEmpty() ? "WARN" : reviewed.isEmpty() ? "INFO" : "OK";
        return new Evidence(24, level, recallText + drillText, limit(details));
    }

    // ---- 工具 ----

    private Map<Long, Batch> batchesOf(List<QualityDecision> list) {
        return batches.findAllById(list.stream().map(QualityDecision::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
    }

    private static boolean isFg(Ctx c, Batch b) {
        Item i = c.items().get(b.getItemId());
        return i != null && i.getItemType() == ItemType.FG;
    }

    private static String name(Ctx c, Long itemId) {
        Item i = c.items().get(itemId);
        return i == null ? String.valueOf(itemId) : i.getName() + "（" + i.getCode() + "）";
    }

    private static List<String> limit(List<String> list) {
        if (list.size() <= MAX_DETAILS) {
            return list;
        }
        List<String> out = new ArrayList<>(list.subList(0, MAX_DETAILS));
        out.add("……另有 " + (list.size() - MAX_DETAILS) + " 处");
        return out;
    }
}
