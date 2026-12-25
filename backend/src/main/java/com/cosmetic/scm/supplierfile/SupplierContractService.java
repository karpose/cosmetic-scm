package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.attachment.AttachmentRepository;
import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ContractStatus;
import com.cosmetic.scm.domain.OwnerType;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SupplierContractKind;
import com.cosmetic.scm.domain.SupplierContractTerm;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.purchase.PurchaseOrderRepository;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;
import com.cosmetic.scm.security.AppUser;
import com.cosmetic.scm.security.CurrentUser;
import com.cosmetic.scm.security.SignatureService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 和物料供应商签的采购合同、质量协议（《化妆品生产质量管理规范》第二十八条第一款）。登记 → 传扫描件 → 提交 →
 * 质量安全负责人对照文本确认写明了哪些约定后签批生效。扫描件里可能有价格，附件按岗位限制。规则见 docs/SRM-默认规则.md。
 */
@Service
@RequiredArgsConstructor
public class SupplierContractService {

    /** 到期前多少天提醒。 */
    public static final int EXPIRY_WARN_DAYS = 30;
    /** 近多少天下过单、现在没有合同的供应商进总览。 */
    private static final int ORDER_DAYS = 90;

    private final SupplierContractRepository contracts;
    private final SupplierFiles files;
    private final PurchaseOrderRepository orders;
    private final PurchaseRuleRepository rules;
    private final AttachmentRepository attachments;
    private final SignatureService signature;
    private final DocNoService docNo;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record Option(String code, String label) {
    }

    public record SaveReq(@NotNull(message = "请选择供应商") Long supplierId, @NotNull(message = "请选择是采购合同还是质量协议") SupplierContractKind kind,
                          @NotBlank(message = "请填写合同名称") @Size(max = 100, message = "合同名称最多 100 个字") String title,
                          @Size(max = 60, message = "合同编号最多 60 个字") String extNo, @NotNull(message = "请选择签订日期") LocalDate signedOn,
                          @NotNull(message = "请选择开始日期") LocalDate validFrom, LocalDate validTo,
                          @Size(max = 500, message = "覆盖的物料最多 500 个字") String scopeText) {
    }

    public record ApproveReq(@NotEmpty(message = "请勾选文本里写明了哪些约定") Set<@NotNull SupplierContractTerm> terms,
                             @NotBlank(message = "请输入签批密码") String password) {
    }

    public record NoteReq(@NotBlank(message = "请填写原因") @Size(max = 300, message = "原因最多 300 个字") String note) {
    }

    /** state 比 status 细：执行中的再分未开始、快到期、已到期。 */
    public record ContractView(Long id, String contractNo, String extNo, Long supplierId, String supplierName, SupplierContractKind kind, String kindLabel,
                               String title, LocalDate signedOn, LocalDate validFrom, LocalDate validTo, String scopeText, ContractStatus status, String state,
                               String stateLabel, Long daysLeft, List<SupplierContractTerm> terms, String termLabels, String createdBy, LocalDateTime createdAt,
                               String submittedBy, LocalDateTime submittedAt, String rejectNote, String approvedBy, LocalDateTime approvedAt, String endedBy,
                               LocalDateTime endedAt, String endReason) {
    }

    public record GapView(Long supplierId, String supplierCode, String supplierName, String text) {
    }

    public record Overview(List<ContractView> contracts, List<GapView> gaps, boolean requireForOrder, List<Option> kinds, List<Option> terms) {
    }

    /** gaps 是合格名录里还缺合同依据的供应商。 */
    @Transactional(readOnly = true)
    public Overview overview() {
        return new Overview(views(contracts.findTop300ByOrderByIdDesc()),
                gaps(lookup.partnerMap().values().stream().filter(p -> p.getKind() == PartnerKind.SUPPLIER && p.isQualified()).map(Partner::getId).toList()),
                rules.current().isRequireContract(),
                Arrays.stream(SupplierContractKind.values()).map(k -> new Option(k.name(), k.getLabel())).toList(),
                Arrays.stream(SupplierContractTerm.values()).map(k -> new Option(k.name(), k.getLabel())).toList());
    }

    @Transactional(readOnly = true)
    public List<ContractView> listAll() {
        return views(contracts.findAllByOrderByIdDesc());
    }

    @Transactional(readOnly = true)
    public List<ContractView> pending() {
        return views(contracts.findByStatusInOrderById(List.of(ContractStatus.PENDING)));
    }

    /** 30 天内到期、还没有登记续签的（草稿不算）。 */
    @Transactional(readOnly = true)
    public List<ContractView> expiring() {
        LocalDate today = time.today();
        List<SupplierContract> live = contracts.findByStatusInOrderById(List.of(ContractStatus.ACTIVE, ContractStatus.PENDING));
        return views(live.stream().filter(c -> c.getStatus() == ContractStatus.ACTIVE && c.getValidTo() != null && !c.getValidTo().isBefore(today)
                        && !c.getValidTo().isAfter(today.plusDays(EXPIRY_WARN_DAYS)))
                .filter(c -> live.stream().noneMatch(n -> !n.getId().equals(c.getId()) && n.getSupplierId().equals(c.getSupplierId()) && n.getKind() == c.getKind()
                        && (n.getValidTo() == null || n.getValidTo().isAfter(c.getValidTo())))).toList());
    }

    /** 有没收完的采购单或近 90 天下过单，现在缺合同依据的供应商。 */
    @Transactional(readOnly = true)
    public List<GapView> orderingGaps() {
        return gaps(orders.findActiveSupplierIds(time.today().minusDays(ORDER_DAYS)));
    }

    private List<GapView> gaps(List<Long> supplierIds) {
        Map<Long, Partner> pm = lookup.partnerMap();
        return files.contractGaps(supplierIds).entrySet().stream()
                .map(e -> new GapView(e.getKey(), pm.get(e.getKey()).getCode(), pm.get(e.getKey()).getName(), e.getValue()))
                .sorted(Comparator.comparing(GapView::supplierCode)).toList();
    }

    @Transactional
    public ContractView create(SaveReq req) {
        Partner s = validate(req);
        SupplierContract c = new SupplierContract();
        c.setContractNo(docNo.next("CG", time.today()));
        apply(c, req);
        c.setStatus(ContractStatus.DRAFT);
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        contracts.save(c);
        audit.log("登记" + c.getKind().getLabel(), c.getContractNo(), describe(c, s));
        return view(c);
    }

    @LocksFirst
    @Transactional
    public ContractView update(Long id, SaveReq req) {
        SupplierContract c = lock(id, ContractStatus.DRAFT, "修改");
        String before = describe(c, lookup.partner(c.getSupplierId()));
        Partner s = validate(req);
        apply(c, req);
        contracts.save(c);
        audit.log("修改" + c.getKind().getLabel(), c.getContractNo(), "修改前：" + before + "；修改后：" + describe(c, s));
        return view(c);
    }

    @LocksFirst
    @Transactional
    public ContractView submit(Long id) {
        SupplierContract c = lock(id, ContractStatus.DRAFT, "提交签批");
        requireScan(c, "提交签批");
        c.setStatus(ContractStatus.PENDING);
        c.setSubmittedBy(currentUser.usernameOrSystem());
        c.setSubmittedAt(time.now());
        c.setRejectNote(null);
        contracts.save(c);
        audit.log("提交" + c.getKind().getLabel() + "签批", c.getContractNo(), lookup.partner(c.getSupplierId()).getName() + "，" + term(c));
        return view(c);
    }

    /** 质量安全负责人对照文本签批，不能是登记人或提交人。 */
    @LocksFirst
    @Transactional
    public ContractView approve(Long id, ApproveReq req) {
        SupplierContract c = lock(id, ContractStatus.PENDING, "签批");
        AppUser signer = signature.verify(req.password());
        if (signer.getUsername().equals(c.getCreatedBy()) || signer.getUsername().equals(c.getSubmittedBy())) {
            throw new BizException("签批人不能是登记人或提交人");
        }
        requireScan(c, "签批");
        c.setTerms(req.terms().stream().sorted().map(Enum::name).collect(Collectors.joining(",")));
        c.setStatus(ContractStatus.ACTIVE);
        c.setApprovedBy(signer.getUsername());
        c.setApprovedAt(time.now());
        contracts.save(c);
        audit.log("签批" + c.getKind().getLabel(), c.getContractNo(), lookup.partner(c.getSupplierId()).getName() + "，" + term(c) + "，写明了" + termLabels(c));
        return view(c);
    }

    @LocksFirst
    @Transactional
    public ContractView reject(Long id, NoteReq req) {
        SupplierContract c = lock(id, ContractStatus.PENDING, "退回");
        c.setStatus(ContractStatus.DRAFT);
        c.setRejectNote(req.note().trim());
        contracts.save(c);
        audit.log("退回" + c.getKind().getLabel(), c.getContractNo(), lookup.partner(c.getSupplierId()).getName(), c.getRejectNote());
        return view(c);
    }

    /** 提前终止。之前下的单仍按这份合同算。 */
    @LocksFirst
    @Transactional
    public ContractView terminate(Long id, NoteReq req) {
        return end(lock(id, ContractStatus.ACTIVE, "终止"), ContractStatus.TERMINATED, "终止", req);
    }

    @LocksFirst
    @Transactional
    public ContractView voidDraft(Long id, NoteReq req) {
        return end(lock(id, ContractStatus.DRAFT, "作废"), ContractStatus.VOID, "作废", req);
    }

    private ContractView end(SupplierContract c, ContractStatus to, String action, NoteReq req) {
        c.setStatus(to);
        c.setEndedBy(currentUser.usernameOrSystem());
        c.setEndedAt(time.now());
        c.setEndReason(req.note().trim());
        contracts.save(c);
        audit.log(action + c.getKind().getLabel(), c.getContractNo(), lookup.partner(c.getSupplierId()).getName() + "，" + term(c), c.getEndReason());
        return view(c);
    }

    private SupplierContract lock(Long id, ContractStatus need, String action) {
        SupplierContract c = contracts.lockById(id).orElseThrow(() -> BizException.notFound("采购合同"));
        if (c.getStatus() != need) {
            throw new BizException(c.getContractNo() + " 当前为“" + c.getStatus().getLabel() + "”，不能" + action);
        }
        return c;
    }

    private void requireScan(SupplierContract c, String action) {
        if (!attachments.existsByOwnerTypeAndOwnerId(OwnerType.SUPPLIER_CONTRACT, c.getId())) {
            throw new BizException("还没有上传双方签字盖章的扫描件，不能" + action);
        }
    }

    private Partner validate(SaveReq req) {
        Partner s = lookup.partner(req.supplierId());
        if (s.getKind() != PartnerKind.SUPPLIER) {
            throw new BizException(s.getName() + " 不是物料供应商" + (s.getKind() == PartnerKind.OEM ? "，委托生产合同请到“委托生产合同”里登记" : ""));
        }
        if (req.signedOn().isAfter(time.today())) {
            throw new BizException("签订日期不能晚于今天");
        }
        if (req.validTo() != null && req.validTo().isBefore(req.validFrom())) {
            throw new BizException("结束日期不能早于开始日期");
        }
        return s;
    }

    private static void apply(SupplierContract c, SaveReq req) {
        c.setSupplierId(req.supplierId());
        c.setKind(req.kind());
        c.setTitle(req.title().trim());
        c.setExtNo(blankToNull(req.extNo()));
        c.setSignedOn(req.signedOn());
        c.setValidFrom(req.validFrom());
        c.setValidTo(req.validTo());
        c.setScopeText(blankToNull(req.scopeText()));
    }

    private static String describe(SupplierContract c, Partner s) {
        return s.getName() + "，" + c.getKind().getLabel() + "“" + c.getTitle() + "”" + (c.getExtNo() == null ? "" : "（" + c.getExtNo() + "）") + "，" + c.getSignedOn() + " 签订，"
                + term(c) + (c.getScopeText() == null ? "" : "，覆盖 " + c.getScopeText());
    }

    private static String term(SupplierContract c) {
        return c.getValidFrom() + " 至 " + (c.getValidTo() == null ? "没有约定结束日期" : c.getValidTo().toString());
    }

    private static String termLabels(SupplierContract c) {
        return SupplierFiles.terms(c).stream().map(SupplierContractTerm::getLabel).collect(Collectors.joining("、"));
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private ContractView view(SupplierContract c) {
        return views(List.of(c)).get(0);
    }

    private List<ContractView> views(List<SupplierContract> list) {
        Map<Long, Partner> pm = lookup.partnerMap();
        LocalDate today = time.today();
        return list.stream().map(c -> {
            Long left = c.getStatus() != ContractStatus.ACTIVE || c.getValidTo() == null ? null : ChronoUnit.DAYS.between(today, c.getValidTo());
            String state = c.getStatus().name();
            String label = c.getStatus().getLabel();
            if (c.getStatus() == ContractStatus.ACTIVE) {
                if (c.getValidFrom().isAfter(today)) {
                    state = "FUTURE";
                    label = "未开始";
                } else if (left != null && left < 0) {
                    state = "EXPIRED";
                    label = "已到期";
                } else if (left != null && left <= EXPIRY_WARN_DAYS) {
                    state = "EXPIRING";
                    label = "快到期";
                } else {
                    label = "执行中";
                }
            }
            return new ContractView(c.getId(), c.getContractNo(), c.getExtNo(), c.getSupplierId(), pm.get(c.getSupplierId()).getName(), c.getKind(), c.getKind().getLabel(),
                    c.getTitle(), c.getSignedOn(), c.getValidFrom(), c.getValidTo(), c.getScopeText(), c.getStatus(), state, label, left,
                    List.copyOf(SupplierFiles.terms(c)), termLabels(c), c.getCreatedBy(), c.getCreatedAt(), c.getSubmittedBy(), c.getSubmittedAt(), c.getRejectNote(),
                    c.getApprovedBy(), c.getApprovedAt(), c.getEndedBy(), c.getEndedAt(), c.getEndReason());
        }).toList();
    }
}
