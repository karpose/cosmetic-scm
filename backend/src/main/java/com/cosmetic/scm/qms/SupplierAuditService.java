package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.AuditType;
import com.cosmetic.scm.domain.BatchStatus;
import com.cosmetic.scm.domain.CapaSource;
import com.cosmetic.scm.domain.CapaType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.rules.ApprovedListRule;
import com.cosmetic.scm.domain.rules.SupplierScore;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.AppUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 供应商和受托厂审核。结论直接决定能不能继续下单：不合格移出合格名录，合格恢复；
 * 有条件合格默认不改变名录状态，采购规则（PurchaseRule）设成可以下单后和合格一样列入。到期提醒按下次审核日期计算。
 */
@Service
@RequiredArgsConstructor
public class SupplierAuditService {

    /** 下次审核日期前多少天开始提醒。 */
    public static final int DUE_WARN_DAYS = 30;
    /** 来料合格率的统计窗口。 */
    private static final int STATS_MONTHS = 12;

    private final SupplierAuditRepository audits;
    private final SupplierAuditPlanRepository plans;
    private final PartnerRepository partners;
    private final BatchRepository batches;
    private final CapaRepository capas;
    private final DeviationService deviations;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final com.cosmetic.scm.security.CurrentUser currentUser;
    private final com.cosmetic.scm.purchase.PurchaseOrderRepository purchaseOrders;
    private final com.cosmetic.scm.purchase.PurchaseRuleRepository purchaseRules;

    public record AuditReq(@NotNull(message = "请选择被审核单位") Long partnerId,
                           @NotNull(message = "请选择审核日期") LocalDate auditDate,
                           @NotNull AuditType auditType,
                           @Min(0) @Max(100) Integer score,
                           @NotNull AuditResult result,
                           @Size(max = 1000) String findings,
                           @NotBlank(message = "请填写审核员") @Size(max = 100) String auditor,
                           LocalDate nextAuditDate,
                           @NotBlank(message = "请输入签批密码") String password,
                           AuditResult systemResult, @Size(max = 500, message = "质量管理体系评估最多 500 个字") String systemNote,
                           AuditResult capacityResult, @Size(max = 500, message = "生产能力评估最多 500 个字") String capacityNote,
                           @Valid CapaPart capa) {

        /** 不登记整改。 */
        public AuditReq(Long partnerId, LocalDate auditDate, AuditType auditType, Integer score, AuditResult result, String findings,
                        String auditor, LocalDate nextAuditDate, String password, AuditResult systemResult, String systemNote,
                        AuditResult capacityResult, String capacityNote) {
            this(partnerId, auditDate, auditType, score, result, findings, auditor, nextAuditDate, password, systemResult, systemNote, capacityResult, capacityNote, null);
        }

        /** 供应商的审核，不分体系和产能。 */
        public AuditReq(Long partnerId, LocalDate auditDate, AuditType auditType, Integer score, AuditResult result, String findings,
                        String auditor, LocalDate nextAuditDate, String password) {
            this(partnerId, auditDate, auditType, score, result, findings, auditor, nextAuditDate, password, null, null, null, null, null);
        }
    }

    /** 审核或变化评估要供应商整改的，生成 CAPA 跟踪。 */
    public record CapaPart(@NotNull(message = "请选择纠正还是预防") CapaType actionType,
                           @NotBlank(message = "请填写整改措施") @Size(max = 900, message = "整改措施最多 900 字") String description,
                           @NotBlank(message = "请填写整改负责人") @Size(max = 64, message = "负责人最多 64 个字") String owner,
                           @NotNull(message = "请选择整改期限") LocalDate dueDate) {

        public void requireDue(LocalDate today) {
            if (dueDate.isBefore(today)) {
                throw new BizException("整改期限不能早于今天");
            }
        }

        public DeviationService.CapaReq toReq(CapaSource source, String sourceNo, String prefix) {
            return new DeviationService.CapaReq(source, sourceNo, null, actionType, prefix + description.trim(), owner, dueDate);
        }
    }

    public record AuditView(Long id, String auditNo, Long partnerId, String partnerName, LocalDate auditDate,
                            AuditType auditType, String auditTypeLabel, Integer score, AuditResult result,
                            String resultLabel, String findings, String auditor, LocalDate nextAuditDate,
                            String signedBy, LocalDateTime signedAt, String systemResultLabel, String systemNote,
                            String capacityResultLabel, String capacityNote, String licenseNo, LocalDate licenseExpiry,
                            List<CapaRef> capas) {
    }

    public record CapaRef(String capaNo, String statusLabel) {
    }

    /** dueState: NONE（没审核过）/ OK / DUE（快到期）/ OVERDUE；licenseState: EXPIRED/EXPIRING/OK/NONE；complianceRisk: HIGH/MEDIUM/OK。 */
    public record PartnerRow(Long partnerId, String code, String name, String kindLabel, boolean oem, boolean qualified, boolean critical,
                             LocalDate lastAuditDate, String lastResultLabel, LocalDate nextAuditDate, String dueState,
                             Long dueDaysLeft, long received, long rejected, long dueTotal, long onTime,
                             Integer score, String grade,
                             String licenseNo, LocalDate licenseExpiry, String licenseState, Long licenseDaysLeft,
                             String complianceRisk, String complianceRiskLabel) {
    }

    public record PlanReq(@NotNull(message = "请填写计划年份") Integer planYear,
                          @NotNull(message = "请选择供应商/受托厂") Long partnerId,
                          @NotNull(message = "请选择计划月份") @Min(1) @Max(12) Integer plannedMonth,
                          @NotNull(message = "请选择审核方式") AuditType auditType,
                          @Size(max = 300) String note) {
    }

    public record PlanView(Long id, int planYear, Long partnerId, String partnerName, int plannedMonth,
                           AuditType auditType, String auditTypeLabel, String status, Long auditId, String note,
                           String createdBy, LocalDateTime createdAt) {
    }

    @Transactional(readOnly = true)
    public List<AuditView> list() {
        return views(audits.findAllByOrderByIdDesc());
    }

    /** 全部审核记录，导出用。 */
    @Transactional(readOnly = true)
    public List<AuditView> listAll() {
        return views(audits.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<PlanView> listPlans(Integer year) {
        List<SupplierAuditPlan> list = year == null ? plans.findAllByOrderByPlanYearDescPlannedMonthAscIdAsc()
                : plans.findByPlanYearOrderByPlannedMonthAscIdAsc(year);
        Map<Long, Partner> pm = lookup.partnerMap();
        return list.stream().map(pl -> new PlanView(pl.getId(), pl.getPlanYear(), pl.getPartnerId(),
                pm.containsKey(pl.getPartnerId()) ? pm.get(pl.getPartnerId()).getName() : "", pl.getPlannedMonth(),
                pl.getAuditType(), pl.getAuditType().getLabel(), pl.getStatus(), pl.getAuditId(), pl.getNote(),
                pl.getCreatedBy(), pl.getCreatedAt())).toList();
    }

    @Transactional
    public PlanView createPlan(PlanReq req) {
        Partner p = lookup.partner(req.partnerId());
        if (!p.getKind().audited()) {
            throw new BizException(p.getName() + " 不是供应商或受托厂，无需制定审核计划");
        }
        SupplierAuditPlan pl = new SupplierAuditPlan();
        pl.setPlanYear(req.planYear());
        pl.setPartnerId(p.getId());
        pl.setPlannedMonth(req.plannedMonth());
        pl.setAuditType(req.auditType());
        pl.setStatus("PLANNED");
        pl.setNote(req.note() == null || req.note().isBlank() ? null : req.note().trim());
        pl.setCreatedBy(currentUser.usernameOrSystem());
        pl.setCreatedAt(time.now());
        plans.save(pl);
        audit.log("制定供应商审核计划", p.getCode(), req.planYear() + " 年 " + req.plannedMonth() + " 月计划审核 " + p.getName(), pl.getNote());
        return new PlanView(pl.getId(), pl.getPlanYear(), pl.getPartnerId(), p.getName(), pl.getPlannedMonth(),
                pl.getAuditType(), pl.getAuditType().getLabel(), pl.getStatus(), pl.getAuditId(), pl.getNote(),
                pl.getCreatedBy(), pl.getCreatedAt());
    }

    @Transactional
    public PlanView completePlan(Long planId, Long auditId) {
        SupplierAuditPlan pl = plans.findById(planId).orElseThrow(() -> BizException.notFound("审核计划"));
        if (!"PLANNED".equals(pl.getStatus())) {
            throw new BizException("审核计划当前状态为 " + pl.getStatus() + "，不能标记完成");
        }
        if (auditId != null) {
            audits.findById(auditId).orElseThrow(() -> BizException.notFound("审核记录"));
            pl.setAuditId(auditId);
        }
        pl.setStatus("DONE");
        plans.save(pl);
        Partner p = lookup.partner(pl.getPartnerId());
        audit.log("完成供应商审核计划", p.getCode(), pl.getPlanYear() + " 年审核计划已完成");
        return new PlanView(pl.getId(), pl.getPlanYear(), pl.getPartnerId(), p.getName(), pl.getPlannedMonth(),
                pl.getAuditType(), pl.getAuditType().getLabel(), pl.getStatus(), pl.getAuditId(), pl.getNote(),
                pl.getCreatedBy(), pl.getCreatedAt());
    }

    @Transactional
    public PlanView cancelPlan(Long planId, String reason) {
        SupplierAuditPlan pl = plans.findById(planId).orElseThrow(() -> BizException.notFound("审核计划"));
        if (!"PLANNED".equals(pl.getStatus())) {
            throw new BizException("审核计划当前状态为 " + pl.getStatus() + "，不能取消");
        }
        pl.setStatus("CANCELLED");
        if (reason != null && !reason.isBlank()) {
            pl.setNote((pl.getNote() == null ? "" : pl.getNote() + "；") + "取消原因：" + reason.trim());
        }
        plans.save(pl);
        Partner p = lookup.partner(pl.getPartnerId());
        audit.log("取消供应商审核计划", p.getCode(), pl.getPlanYear() + " 年审核计划已取消", reason);
        return new PlanView(pl.getId(), pl.getPlanYear(), pl.getPartnerId(), p.getName(), pl.getPlannedMonth(),
                pl.getAuditType(), pl.getAuditType().getLabel(), pl.getStatus(), pl.getAuditId(), pl.getNote(),
                pl.getCreatedBy(), pl.getCreatedAt());
    }

    /** 最近一次审核是“有条件合格”，还没有整改（CAPA）的单位。 */
    @Transactional(readOnly = true)
    public List<AuditView> withoutRectification() {
        return views(audits.findLatestPerPartner().stream().filter(a -> a.getResult() == AuditResult.CONDITIONAL).toList()).stream()
                .filter(a -> a.capas().isEmpty()).toList();
    }

    @Transactional(readOnly = true)
    public List<PartnerRow> partnerRows() {
        Stats st = stats();
        Map<Long, SupplierAudit> latestByPartner = audits.findLatestPerPartner().stream()
                .collect(Collectors.toMap(SupplierAudit::getPartnerId, a -> a, (x, y) -> x));
        List<PartnerRow> out = new ArrayList<>();
        for (Partner p : partners.findAll()) {
            if (p.getKind().audited()) {
                out.add(toRow(p, st, latestByPartner.get(p.getId())));
            }
        }
        out.sort(Comparator.comparingInt((PartnerRow r) -> riskOrder(r.complianceRisk())).thenComparing(PartnerRow::code));
        return out;
    }

    /** 单个单位的一行，供应商门户用。 */
    @Transactional(readOnly = true)
    public PartnerRow rowOf(Long partnerId) {
        List<SupplierAudit> history = audits.findByPartnerIdOrderByAuditDateDescIdDesc(partnerId);
        return toRow(lookup.partner(partnerId), stats(), history.isEmpty() ? null : history.get(0));
    }

    private record Stats(LocalDate today, Map<Long, Object[]> batches, Map<Long, Object[]> delivery) {
    }

    private Stats stats() {
        LocalDate today = time.today();
        LocalDate since = today.minusMonths(STATS_MONTHS);
        Map<Long, Object[]> bm = new java.util.HashMap<>();
        for (Object[] row : batches.statsByPartner(since, BatchStatus.REJECTED)) {
            bm.put((Long) row[0], row);
        }
        Map<Long, Object[]> dm = new java.util.HashMap<>();
        for (Object[] row : purchaseOrders.deliveryStats(since, today, List.of(PoStatus.RECEIVED, PoStatus.CLOSED), PoStatus.RECEIVED, PoStatus.CANCELLED)) {
            dm.put((Long) row[0], row);
        }
        return new Stats(today, bm, dm);
    }

    private PartnerRow toRow(Partner p, Stats st, SupplierAudit last) {
        LocalDate next = last == null ? null : last.getNextAuditDate();
        Long days = next == null ? null : ChronoUnit.DAYS.between(st.today(), next);
        String state = last == null ? "NONE" : days == null ? "OK" : days < 0 ? "OVERDUE" : days <= DUE_WARN_DAYS ? "DUE" : "OK";
        Object[] b = st.batches().get(p.getId());
        long received = b == null ? 0 : ((Number) b[1]).longValue();
        long rejected = b == null ? 0 : ((Number) b[2]).longValue();
        Object[] d = st.delivery().get(p.getId());
        long dueTotal = d == null ? 0 : ((Number) d[1]).longValue();
        long onTime = d == null ? 0 : ((Number) d[2]).longValue();
        // 受托厂按成品、交期和用料另算（production/FactoryPerformance），这里只有审核结论，算出来会误导
        SupplierScore.Result score = p.getKind() == PartnerKind.OEM ? null : SupplierScore.of(received, rejected, dueTotal, onTime,
                last == null ? null : SupplierScore.AuditLevel.valueOf(last.getResult().name()));
        LocalDate licExp = p.getLicenseExpiry();
        Long licDays = licExp == null ? null : ChronoUnit.DAYS.between(st.today(), licExp);
        String licState = licExp == null ? "NONE" : licDays < 0 ? "EXPIRED" : licDays <= 60 ? "EXPIRING" : "OK";
        String risk;
        String riskLabel;
        if (!p.isQualified() || "EXPIRED".equals(licState) || "OVERDUE".equals(state)) {
            risk = "HIGH";
            riskLabel = "高风险";
        } else if ("EXPIRING".equals(licState) || "DUE".equals(state)
                || ("NONE".equals(state) && (p.isCriticalSupplier() || p.getKind() == PartnerKind.OEM))) {
            risk = "MEDIUM";
            riskLabel = "需关注";
        } else {
            risk = "OK";
            riskLabel = "合规";
        }
        return new PartnerRow(p.getId(), p.getCode(), p.getName(), p.getKind().getLabel(), p.getKind() == PartnerKind.OEM, p.isQualified(), p.isCriticalSupplier(),
                last == null ? null : last.getAuditDate(), last == null ? null : last.getResult().getLabel(), next, state, days,
                received, rejected, dueTotal, onTime, score == null ? null : score.score(), score == null ? null : score.grade(),
                p.getLicenseNo(), licExp, licState, licDays, risk, riskLabel);
    }

    private static int riskOrder(String risk) {
        return switch (risk) {
            case "HIGH" -> 0;
            case "MEDIUM" -> 1;
            default -> 2;
        };
    }

    /**
     * 登记审核结论。合格名录以审核日期最近的一次“合格”或“不合格”为准，补录以前的审核不会盖掉后来的结论；
     * “有条件合格”算不算看采购规则。先锁规则再锁单位：改规则、同一家的两次审核、主数据修改要排队。
     */
    @Transactional
    @com.cosmetic.scm.common.LocksFirst
    public AuditView create(AuditReq req, AppUser signer) {
        boolean conditionalQualifies = purchaseRules.lockCurrent().isConditionalQualifies();
        Partner p = partners.lockById(req.partnerId()).orElseThrow(() -> BizException.notFound("往来单位"));
        if (!p.getKind().audited()) {
            throw new BizException(p.getName() + " 不是供应商或受托厂，不需要审核");
        }
        LocalDate today = time.today();
        if (req.auditDate().isAfter(today)) {
            throw new BizException("审核日期不能晚于今天");
        }
        if (req.result() != AuditResult.FAIL && req.nextAuditDate() == null) {
            throw new BizException("请填写下次审核日期");
        }
        if (req.nextAuditDate() != null && !req.nextAuditDate().isAfter(req.auditDate())) {
            throw new BizException("下次审核日期要晚于本次审核日期");
        }
        if (req.result() != AuditResult.PASS && (req.findings() == null || req.findings().isBlank())) {
            throw new BizException("结论不是合格时请写明发现的问题");
        }
        if (req.capa() != null) {
            if (req.result() == AuditResult.PASS) {
                throw new BizException("结论是合格的不用登记整改");
            }
            req.capa().requireDue(today);
        }
        boolean oem = p.getKind() == PartnerKind.OEM;
        if (oem) {
            requireParts(req);
        }
        SupplierAudit a = new SupplierAudit();
        if (oem) {
            a.setSystemResult(req.systemResult());
            a.setSystemNote(req.systemNote().trim());
            a.setCapacityResult(req.capacityResult());
            a.setCapacityNote(req.capacityNote().trim());
            a.setLicenseNo(p.getLicenseNo());
            a.setLicenseExpiry(p.getLicenseExpiry());
        }
        a.setAuditNo(docNo.next("SA", today));
        a.setPartnerId(p.getId());
        a.setAuditDate(req.auditDate());
        a.setAuditType(req.auditType());
        a.setScore(req.score());
        a.setResult(req.result());
        a.setFindings(req.findings() == null || req.findings().isBlank() ? null : req.findings().trim());
        a.setAuditor(req.auditor().trim());
        a.setNextAuditDate(req.nextAuditDate());
        a.setSignedBy(signer.getDisplayName());
        a.setSignedAt(time.now());
        audits.save(a);

        boolean before = p.isQualified();
        SupplierAudit deciding = ApprovedListRule.deciding(audits.findByPartnerIdOrderByAuditDateDescIdDesc(p.getId()),
                SupplierAudit::getResult, conditionalQualifies).orElse(null);
        if (deciding != null) {
            p.setQualified(deciding.getResult() != AuditResult.FAIL);
        }
        partners.save(p);
        String nameList;
        if (before != p.isQualified()) {
            nameList = p.isQualified() ? "，列入合格名录" : "，移出合格名录并停止下单";
        } else if (deciding != null && !deciding.getId().equals(a.getId())
                && (conditionalQualifies || req.result() != AuditResult.CONDITIONAL)) {
            nameList = "，补录的审核早于 " + deciding.getAuditNo() + "（" + deciding.getAuditDate() + "，"
                    + deciding.getResult().getLabel() + "），合格名录不变";
        } else {
            nameList = "";
        }
        audit.log("供应商审核", a.getAuditNo(), p.getName() + " " + req.result().getLabel()
                + (req.score() == null ? "" : "（" + req.score() + " 分）")
                + (oem ? "，质量管理体系" + req.systemResult().getLabel() + "，生产能力" + req.capacityResult().getLabel() : "") + nameList + "，签批人 " + signer.getDisplayName(), a.getFindings());
        if (req.capa() != null) {
            deviations.createCapa(req.capa().toReq(CapaSource.AUDIT, a.getAuditNo(), "审核发现（" + p.getName() + "）："));
        }
        return views(List.of(a)).get(0);
    }

    /** 受托厂的审核要分别评估质量管理体系运行和实际生产能力，过程和结果都要有记录（检查要点第 6 项）。 */
    private static void requireParts(AuditReq req) {
        if (req.systemResult() == null || req.systemNote() == null || req.systemNote().isBlank()
                || req.capacityResult() == null || req.capacityNote() == null || req.capacityNote().isBlank()) {
            throw new BizException("受托生产企业的审核要分别填写质量管理体系运行和生产能力的结论、评估情况");
        }
        if (com.cosmetic.scm.domain.rules.OemAuditRule.tooGood(req.result(), req.systemResult(), req.capacityResult())) {
            throw new BizException("审核结论不能好于分项：质量管理体系" + req.systemResult().getLabel() + "，生产能力" + req.capacityResult().getLabel()
                    + "，结论最好只能是“" + com.cosmetic.scm.domain.rules.OemAuditRule.worse(req.systemResult(), req.capacityResult()).getLabel() + "”");
        }
    }

    private static String label(AuditResult r) {
        return r == null ? null : r.getLabel();
    }

    private List<AuditView> views(List<SupplierAudit> list) {
        Map<Long, Partner> pm = lookup.partnerMap();
        Map<String, List<CapaRef>> capaOf = capas.findBySourceTypeAndSourceNoInOrderById(CapaSource.AUDIT, list.stream().map(SupplierAudit::getAuditNo).toList()).stream()
                .collect(Collectors.groupingBy(Capa::getSourceNo, Collectors.mapping(c -> new CapaRef(c.getCapaNo(), c.getStatus().getLabel()), Collectors.toList())));
        return list.stream().map(a -> toView(a, pm, capaOf.getOrDefault(a.getAuditNo(), List.of()))).toList();
    }

    private static AuditView toView(SupplierAudit a, Map<Long, Partner> pm, List<CapaRef> capaRefs) {
        return new AuditView(a.getId(), a.getAuditNo(), a.getPartnerId(), pm.get(a.getPartnerId()).getName(), a.getAuditDate(),
                a.getAuditType(), a.getAuditType().getLabel(), a.getScore(), a.getResult(), a.getResult().getLabel(),
                a.getFindings(), a.getAuditor(), a.getNextAuditDate(), a.getSignedBy(), a.getSignedAt(),
                label(a.getSystemResult()), a.getSystemNote(), label(a.getCapacityResult()), a.getCapacityNote(), a.getLicenseNo(), a.getLicenseExpiry(), capaRefs);
    }
}
