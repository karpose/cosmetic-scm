package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.AuditResult;
import com.cosmetic.scm.domain.RaiseFreeMode;
import com.cosmetic.scm.domain.ShelfFrom;
import com.cosmetic.scm.domain.rules.ApprovedListRule;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.qms.SupplierAudit;
import com.cosmetic.scm.qms.SupplierAuditRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.PriceAccess;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 页面上能改的采购规则：“有条件合格”的供应商能不能下单、没列入合格名录的来源能不能下单和放行（质量安全负责人改），
 * 采购改价的免签额度和采购单审批线（财务或管理员改）。
 * 修改都要输入签批密码、写原因，留下改前改后的值。
 */
@Service
@RequiredArgsConstructor
public class PurchaseRuleService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final PurchaseRuleRepository rules;
    private final PurchaseRuleChangeRepository changes;
    private final SupplierAuditRepository audits;
    private final PartnerRepository partners;
    private final SignatureService signature;
    private final AuditService audit;
    private final TimeProvider time;

    public record ConditionalReq(@NotNull(message = "请选择能不能下单") Boolean qualifies,
                                 @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                                 @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ListedSourceReq(@NotNull(message = "请选择拦住还是只提醒") Boolean required,
                                  @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                                  @NotBlank(message = "请输入签批密码") String password) {
    }

    public record RaiseFreeReq(@NotNull(message = "请选择免签方式") RaiseFreeMode mode,
                               @DecimalMin(value = "0", message = "免签额度不能为负") @Digits(integer = 12, fraction = 2, message = "免签额度最多 2 位小数") BigDecimal value,
                               @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                               @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 两个数都留空就是不按金额审批。 */
    public record PoApprovalReq(@DecimalMin(value = "0.01", message = "审批线要大于 0") @Digits(integer = 12, fraction = 2, message = "审批线最多 2 位小数") BigDecimal approveFrom,
                                @DecimalMin(value = "0.01", message = "审批线要大于 0") @Digits(integer = 12, fraction = 2, message = "审批线最多 2 位小数") BigDecimal seniorFrom,
                                @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                                @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ReceiptCheckReq(@NotNull(message = "请选择拦住还是只提醒") Boolean required,
                                  @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                                  @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ContractReq(@NotNull(message = "请选择拦住还是只提醒") Boolean required,
                              @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                              @NotBlank(message = "请输入签批密码") String password) {
    }

    public record RawSampleReq(@NotNull(message = "请选择拦住还是只提醒") Boolean required,
                               @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                               @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ShelfFromReq(@NotNull(message = "请选择从哪天算") ShelfFrom from,
                               @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                               @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 都填 0 就是不能超收。 */
    public record OverReceiptReq(@NotNull(message = "请填写原料的超收比例") @DecimalMin(value = "0", message = "超收比例不能为负") @DecimalMax(value = "100", message = "超收比例不能超过 100%") @Digits(integer = 3, fraction = 2, message = "超收比例最多 2 位小数") BigDecimal rmPct,
                                 @NotNull(message = "请填写包材的超收比例") @DecimalMin(value = "0", message = "超收比例不能为负") @DecimalMax(value = "100", message = "超收比例不能超过 100%") @Digits(integer = 3, fraction = 2, message = "超收比例最多 2 位小数") BigDecimal pkPct,
                                 @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                                 @NotBlank(message = "请输入签批密码") String password) {
    }

    /** 计划数量留空就是委托单不审批；填 0 是每张都审批。 */
    public record OemApprovalReq(@PositiveOrZero(message = "审批线不能为负") @Qty BigDecimal approveQty,
                                 @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                                 @NotBlank(message = "请输入签批密码") String password) {
    }

    public record SupplyTermReq(@NotNull(message = "请选择拦住还是只提醒") Boolean enforce,
                                @NotBlank(message = "请填写修改原因") @Size(max = 300) String reason,
                                @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ChangeView(String before, String after, String reason, String changedBy, LocalDateTime changedAt) {
    }

    /** 免签额度、审批线和它们的修改记录是采购金额，没有权限的为 null。 */
    public record RulesView(boolean conditionalQualifies, List<ChangeView> conditionalChanges,
                            boolean requireListedSource, List<ChangeView> listedSourceChanges,
                            RaiseFreeMode raiseFreeMode, BigDecimal raiseFreeValue, String raiseFreeText, List<ChangeView> raiseFreeChanges,
                            BigDecimal approveFrom, BigDecimal seniorFrom, String approvalText, List<ChangeView> approvalChanges,
                            boolean requireReceiptCheck, List<ChangeView> receiptCheckChanges,
                            BigDecimal overReceiptRmPct, BigDecimal overReceiptPkPct, String overReceiptText, List<ChangeView> overReceiptChanges,
                            boolean requireContract, List<ChangeView> contractChanges,
                            boolean requireRawSample, List<ChangeView> rawSampleChanges,
                            BigDecimal oemApproveQty, String oemApprovalText, List<ChangeView> oemApprovalChanges,
                            ShelfFrom fgShelfFrom, String fgShelfFromText, List<ChangeView> shelfFromChanges,
                            boolean enforceSupplyTerm, List<ChangeView> supplyTermChanges) {
    }

    /** 改规则以后名录状态会变的单位。 */
    public record AffectedView(Long partnerId, String code, String name, boolean qualified) {
    }

    @Transactional(readOnly = true)
    public RulesView view() {
        PurchaseRule r = rules.current();
        boolean price = PriceAccess.allowed();
        return new RulesView(r.isConditionalQualifies(), history(PurchaseRuleChange.CONDITIONAL),
                r.isRequireListedSource(), history(PurchaseRuleChange.LISTED_SOURCE),
                price ? r.getRaiseFreeMode() : null, price ? r.getRaiseFreeValue() : null, price ? text(r) : null,
                price ? history(PurchaseRuleChange.RAISE_FREE) : null,
                price ? r.getApproveFrom() : null, price ? r.getSeniorFrom() : null, price ? approvalText(r) : null,
                price ? history(PurchaseRuleChange.PO_APPROVAL) : null,
                r.isRequireReceiptCheck(), history(PurchaseRuleChange.RECEIPT_CHECK),
                r.getOverReceiptRmPct(), r.getOverReceiptPkPct(), overReceiptText(r), history(PurchaseRuleChange.OVER_RECEIPT),
                r.isRequireContract(), history(PurchaseRuleChange.CONTRACT),
                r.isRequireRawSample(), history(PurchaseRuleChange.RAW_SAMPLE),
                r.getOemApproveQty(), oemApprovalText(r), history(PurchaseRuleChange.OEM_APPROVAL),
                r.getFgShelfFrom(), r.getFgShelfFrom().getLabel(), history(PurchaseRuleChange.SHELF_FROM),
                r.isEnforceSupplyTerm(), history(PurchaseRuleChange.SUPPLY_TERM));
    }

    /** 预览：改成 qualifies 以后哪些单位会列入或移出名录。 */
    @Transactional(readOnly = true)
    public List<AffectedView> affected(boolean qualifies) {
        Map<Long, Boolean> target = targets(qualifies);
        return partners.findAllById(target.keySet()).stream()
                .filter(p -> p.getKind().audited() && p.isQualified() != target.get(p.getId()))
                .map(p -> new AffectedView(p.getId(), p.getCode(), p.getName(), target.get(p.getId())))
                .sorted(java.util.Comparator.comparing(AffectedView::code)).toList();
    }

    /** 名录马上按新规则重算，返回变了的单位。锁顺序：规则 → 单位（按 id），和登记供应商审核一致。 */
    @Transactional
    @LocksFirst
    public List<AffectedView> setConditional(ConditionalReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (r.isConditionalQualifies() == req.qualifies()) {
            throw new BizException("现在已经是“" + conditionalText(req.qualifies()) + "”，没有变化");
        }
        r.setConditionalQualifies(req.qualifies());
        rules.save(r);
        String after = conditionalText(req.qualifies());
        String reason = req.reason().trim();
        record(PurchaseRuleChange.CONDITIONAL, conditionalText(!req.qualifies()), after, reason, signer);

        List<AffectedView> out = new ArrayList<>();
        Map<Long, Boolean> target = targets(req.qualifies());
        for (Long id : target.keySet().stream().sorted().toList()) {
            Partner p = partners.lockById(id).orElseThrow();
            boolean qualified = target.get(id);
            if (!p.getKind().audited() || p.isQualified() == qualified) {
                continue;
            }
            p.setQualified(qualified);
            partners.save(p);
            out.add(new AffectedView(id, p.getCode(), p.getName(), qualified));
        }
        audit.log("修改采购规则", "有条件合格能否下单", conditionalText(!req.qualifies()) + " → " + after + "，"
                + (out.isEmpty() ? "合格名录没有变化" : (req.qualifies() ? "列入" : "移出") + "合格名录 " + out.size() + " 家")
                + "，签批人 " + signer.getDisplayName(), reason);
        for (AffectedView v : out) {
            audit.log("合格名录变更", v.code(), v.name() + (v.qualified() ? " 列入合格名录" : " 移出合格名录并停止下单")
                    + "，最近一次审核是有条件合格，规则改成“" + after + "”", reason);
        }
        return out;
    }

    /** 没列入合格物料供应商名录的来源（供应商 × 物料 × 生产企业），下单和检验放行是拦住还是只提醒。 */
    @Transactional
    @LocksFirst
    public RulesView setListedSource(ListedSourceReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (r.isRequireListedSource() == req.required()) {
            throw new BizException("现在已经是“" + listedText(req.required()) + "”，没有变化");
        }
        r.setRequireListedSource(req.required());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.LISTED_SOURCE, listedText(!req.required()), listedText(req.required()), reason, signer);
        audit.log("修改采购规则", "没列入合格名录的来源", listedText(!req.required()) + " → " + listedText(req.required()) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    @Transactional
    @LocksFirst
    public RulesView setRaiseFree(RaiseFreeReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        BigDecimal value = req.mode() == RaiseFreeMode.NONE ? BigDecimal.ZERO : req.value();
        if (req.mode() != RaiseFreeMode.NONE && (value == null || value.signum() <= 0)) {
            throw new BizException("请填写大于 0 的免签额度；都要签批的请选“不免签”");
        }
        if (req.mode() == RaiseFreeMode.PCT && value.compareTo(HUNDRED) > 0) {
            throw new BizException("免签比例不能超过 100%");
        }
        if (r.getRaiseFreeMode() == req.mode() && r.getRaiseFreeValue().compareTo(value) == 0) {
            throw new BizException("免签额度没有变化");
        }
        String before = text(r);
        r.setRaiseFreeMode(req.mode());
        r.setRaiseFreeValue(value);
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.RAISE_FREE, before, text(r), reason, signer);
        audit.logMoney("修改采购规则", "采购改价免签额度", before + " → " + text(r) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 采购单按金额审批。只影响之后的下单、改价和变更，已经在等审批的照旧要批。 */
    @Transactional
    @LocksFirst
    public RulesView setPoApproval(PoApprovalReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (req.seniorFrom() != null && (req.approveFrom() == null || req.seniorFrom().compareTo(req.approveFrom()) < 0)) {
            throw new BizException("财务或管理员审批的金额不能低于开始审批的金额");
        }
        if (same(r.getApproveFrom(), req.approveFrom()) && same(r.getSeniorFrom(), req.seniorFrom())) {
            throw new BizException("审批线没有变化");
        }
        String before = approvalText(r);
        r.setApproveFrom(req.approveFrom());
        r.setSeniorFrom(req.seniorFrom());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.PO_APPROVAL, before, approvalText(r), reason, signer);
        audit.logMoney("修改采购规则", "采购单审批线", before + " → " + approvalText(r) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 没有来料验收记录的批次，检验放行时拦住还是只提醒。 */
    @Transactional
    @LocksFirst
    public RulesView setReceiptCheck(ReceiptCheckReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (r.isRequireReceiptCheck() == req.required()) {
            throw new BizException("现在已经是“" + releaseText(req.required()) + "”，没有变化");
        }
        r.setRequireReceiptCheck(req.required());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.RECEIPT_CHECK, releaseText(!req.required()), releaseText(req.required()), reason, signer);
        audit.log("修改采购规则", "没有来料验收记录的", releaseText(!req.required()) + " → " + releaseText(req.required()) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 没有有效采购合同（写明物料验收标准和双方质量责任）的供应商，下单时拦住还是只提醒。 */
    @Transactional
    @LocksFirst
    public RulesView setContract(ContractReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (r.isRequireContract() == req.required()) {
            throw new BizException("现在已经是“" + contractText(req.required()) + "”，没有变化");
        }
        r.setRequireContract(req.required());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.CONTRACT, contractText(!req.required()), contractText(req.required()), reason, signer);
        audit.log("修改采购规则", "没有有效采购合同的供应商", contractText(!req.required()) + " → " + contractText(req.required()) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 关键原料没有留样的批次，检验放行时拦住还是只提醒。 */
    @Transactional
    @LocksFirst
    public RulesView setRawSample(RawSampleReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (r.isRequireRawSample() == req.required()) {
            throw new BizException("现在已经是“" + releaseText(req.required()) + "”，没有变化");
        }
        r.setRequireRawSample(req.required());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.RAW_SAMPLE, releaseText(!req.required()), releaseText(req.required()), reason, signer);
        audit.log("修改采购规则", "没有留样的关键原料", releaseText(!req.required()) + " → " + releaseText(req.required()) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 用料体灌装的成品有效期从哪天算。只影响之后发料的灌装单，已经发料的按发料时的规则，标签才对得上。 */
    @Transactional
    @LocksFirst
    public RulesView setShelfFrom(ShelfFromReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (r.getFgShelfFrom() == req.from()) {
            throw new BizException("现在已经从" + req.from().getLabel() + "算，没有变化");
        }
        String before = r.getFgShelfFrom().getLabel();
        r.setFgShelfFrom(req.from());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.SHELF_FROM, before, req.from().getLabel(), reason, signer);
        audit.log("修改采购规则", "分段委托的成品有效期从哪天算", before + " → " + req.from().getLabel() + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 允许超收的比例，之后的收货按新比例算。 */
    @Transactional
    @LocksFirst
    public RulesView setOverReceipt(OverReceiptReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (same(r.getOverReceiptRmPct(), req.rmPct()) && same(r.getOverReceiptPkPct(), req.pkPct())) {
            throw new BizException("超收比例没有变化");
        }
        String before = overReceiptText(r);
        r.setOverReceiptRmPct(req.rmPct());
        r.setOverReceiptPkPct(req.pkPct());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.OVER_RECEIPT, before, overReceiptText(r), reason, signer);
        audit.log("修改采购规则", "允许超收的比例", before + " → " + overReceiptText(r) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 委托单按计划数量审批。只影响之后的下单和变更，已经在等审批的照旧要批。 */
    @Transactional
    @LocksFirst
    public RulesView setOemApproval(OemApprovalReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (same(r.getOemApproveQty(), req.approveQty())) {
            throw new BizException("审批线没有变化");
        }
        String before = oemApprovalText(r);
        r.setOemApproveQty(req.approveQty());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.OEM_APPROVAL, before, oemApprovalText(r), reason, signer);
        audit.log("修改采购规则", "委托单审批线", before + " → " + oemApprovalText(r) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    /** 起订量和订货倍数不合时，下单和采购单加量是拦住还是只提醒。 */
    @Transactional
    @LocksFirst
    public RulesView setSupplyTerm(SupplyTermReq req) {
        PurchaseRule r = rules.lockCurrent();
        AppUser signer = signature.verify(req.password());
        if (r.isEnforceSupplyTerm() == req.enforce()) {
            throw new BizException("现在已经是“" + contractText(req.enforce()) + "”，没有变化");
        }
        r.setEnforceSupplyTerm(req.enforce());
        rules.save(r);
        String reason = req.reason().trim();
        record(PurchaseRuleChange.SUPPLY_TERM, contractText(!req.enforce()), contractText(req.enforce()), reason, signer);
        audit.log("修改采购规则", "起订量与订货倍数校验", contractText(!req.enforce()) + " → " + contractText(req.enforce()) + "，签批人 " + signer.getDisplayName(), reason);
        return view();
    }

    private static String oemApprovalText(PurchaseRule r) {
        BigDecimal q = r.getOemApproveQty();
        return q == null ? "不审批" : q.signum() == 0 ? "每张委托单都要审批" : "计划数量 " + q.stripTrailingZeros().toPlainString() + " 起要审批";
    }

    private static String contractText(boolean required) {
        return required ? "不能下单" : "只提醒";
    }

    private static String releaseText(boolean required) {
        return required ? "不能检验放行" : "只提醒";
    }

    private static String overReceiptText(PurchaseRule r) {
        return "原料" + overReceiptText(r.getOverReceiptRmPct()) + "，包材" + overReceiptText(r.getOverReceiptPkPct());
    }

    private static String overReceiptText(BigDecimal pct) {
        return pct.signum() == 0 ? "不能超收" : "最多超收 " + pct.stripTrailingZeros().toPlainString() + "%";
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a == b : a.compareTo(b) == 0;
    }

    private static String approvalText(PurchaseRule r) {
        if (r.getApproveFrom() == null) {
            return "不按金额审批";
        }
        return r.getApproveFrom().stripTrailingZeros().toPlainString() + " 元起要审批"
                + (r.getSeniorFrom() == null ? "" : "，" + r.getSeniorFrom().stripTrailingZeros().toPlainString() + " 元起由财务或管理员审批");
    }

    /** 最近一次审核是“有条件合格”的单位，按规则该不该在名录内。其他单位不受这条规则影响。 */
    private Map<Long, Boolean> targets(boolean qualifies) {
        List<Long> ids = audits.findLatestPerPartner().stream().filter(a -> a.getResult() == AuditResult.CONDITIONAL)
                .map(SupplierAudit::getPartnerId).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<SupplierAudit>> history = audits.findByPartnerIdIn(ids).stream()
                .sorted(java.util.Comparator.comparing(SupplierAudit::getAuditDate).thenComparing(SupplierAudit::getId).reversed())
                .collect(Collectors.groupingBy(SupplierAudit::getPartnerId));
        return history.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                e -> ApprovedListRule.deciding(e.getValue(), SupplierAudit::getResult, qualifies)
                        .map(a -> a.getResult() != AuditResult.FAIL).orElse(false)));
    }

    private void record(String code, String before, String after, String reason, AppUser signer) {
        PurchaseRuleChange c = new PurchaseRuleChange();
        c.setRuleCode(code);
        c.setBeforeText(before);
        c.setAfterText(after);
        c.setReason(reason);
        c.setChangedBy(signer.getDisplayName());
        c.setChangedAt(time.now());
        changes.save(c);
    }

    private List<ChangeView> history(String code) {
        return changes.findTop50ByRuleCodeOrderByIdDesc(code).stream()
                .map(c -> new ChangeView(c.getBeforeText(), c.getAfterText(), c.getReason(), c.getChangedBy(), c.getChangedAt())).toList();
    }

    private static String conditionalText(boolean qualifies) {
        return qualifies ? "可以下单" : "不能下单";
    }

    private static String listedText(boolean required) {
        return required ? "不能下单和放行" : "只提醒";
    }

    public static String text(PurchaseRule r) {
        String value = r.getRaiseFreeValue().signum() == 0 ? "0" : r.getRaiseFreeValue().stripTrailingZeros().toPlainString();
        return switch (r.getRaiseFreeMode()) {
            case NONE -> "不免签";
            case AMOUNT -> "每张单累计多付不超过 " + value + " 元";
            case PCT -> "每张单累计多付不超过基准金额的 " + value + "%";
        };
    }
}
