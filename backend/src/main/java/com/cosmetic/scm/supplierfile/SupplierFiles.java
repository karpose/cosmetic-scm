package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ContractStatus;
import com.cosmetic.scm.domain.SupplierChangeStatus;
import com.cosmetic.scm.domain.SupplierContractTerm;
import com.cosmetic.scm.domain.rules.SupplierContractRule;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.purchase.PurchaseRuleRepository;
import com.cosmetic.scm.qms.SupplierAuditRepository;

import org.springframework.stereotype.Component;

/** 核对物料供应商的合同、证照和条件变化。只读，只依赖仓库接口；下单、收货、总览、上线检查和自查共用。 */
@Component
@RequiredArgsConstructor
public class SupplierFiles {

    private final SupplierContractRepository contracts;
    private final SupplierLicenseRepository licenses;
    private final SupplierChangeRepository changes;
    private final SupplierAuditRepository audits;
    private final PurchaseRuleRepository rules;
    private final TimeProvider time;

    /** blocks 不为空就不能下单，warnings 只提醒。 */
    public record OrderCheck(List<String> blocks, List<String> warnings) {
    }

    public OrderCheck forOrder(Partner supplier) {
        List<String> blocks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (SupplierLicense l : expired(supplier.getId())) {
            (l.isRequired() ? blocks : warnings).add(expiredText(supplier, l));
        }
        String gap = contractGaps(List.of(supplier.getId())).get(supplier.getId());
        if (gap != null) {
            (rules.current().isRequireContract() ? blocks : warnings).add(supplier.getName() + " " + gap);
        }
        for (SupplierChange c : openChanges(supplier.getId())) {
            String msg = supplier.getName() + " " + c.getFoundOn() + " 发现的条件变化"
                    + (c.getStatus() == SupplierChangeStatus.PENDING ? "还没评估" : "要重新审核，还没审核")
                    + "（" + c.getChangeNo() + "）";
            (c.isPauseOrder() ? blocks : warnings).add(c.isPauseOrder() ? msg + "，已暂停新下单" : msg);
        }
        return new OrderCheck(blocks, warnings);
    }

    /** 下单必需且已过期的证照，询价时拦住。 */
    public List<String> expiredRequiredTexts(Partner supplier) {
        return expired(supplier.getId()).stream().filter(SupplierLicense::isRequired)
                .map(l -> expiredText(supplier, l)).toList();
    }

    /** 已过期的证照，收货时提醒。 */
    public List<String> expiredTexts(Partner supplier) {
        return expired(supplier.getId()).stream().map(l -> expiredText(supplier, l)).toList();
    }

    /** 现在缺合同依据的供应商，不缺的不在结果里。 */
    public Map<Long, String> contractGaps(Collection<Long> supplierIds) {
        LocalDate today = time.today();
        Map<Long, List<SupplierContractRule.Contract>> by = signed(supplierIds);
        Map<Long, String> out = new HashMap<>();
        for (Long id : supplierIds) {
            String gap = SupplierContractRule.gapNow(by.getOrDefault(id, List.of()), today);
            if (gap != null) {
                out.put(id, gap);
            }
        }
        return out;
    }

    /** 签批过的合同，按供应商分组（含已终止的），核对以前下的单用 {@link SupplierContractRule#gapOn}。 */
    public Map<Long, List<SupplierContractRule.Contract>> signed(Collection<Long> supplierIds) {
        if (supplierIds.isEmpty()) {
            return Map.of();
        }
        return contracts.findBySupplierIdInAndStatusIn(supplierIds, List.of(ContractStatus.ACTIVE, ContractStatus.TERMINATED)).stream()
                .collect(Collectors.groupingBy(SupplierContract::getSupplierId, Collectors.mapping(SupplierFiles::rule, Collectors.toList())));
    }

    /** 还没评估的，和评估为要重新审核、之后还没登记审核的。 */
    public List<SupplierChange> openChanges() {
        return open(changes.findByStatusInOrderById(UNRESOLVED));
    }

    private static final List<SupplierChangeStatus> UNRESOLVED = List.of(SupplierChangeStatus.PENDING, SupplierChangeStatus.REAUDIT);

    private List<SupplierChange> openChanges(Long supplierId) {
        return open(changes.findBySupplierIdAndStatusInOrderById(supplierId, UNRESOLVED));
    }

    private List<SupplierChange> open(List<SupplierChange> list) {
        Map<Long, LocalDate> audited = lastAudits(list);
        return list.stream().filter(c -> c.getStatus() == SupplierChangeStatus.PENDING || !reaudited(c, audited.get(c.getSupplierId()))).toList();
    }

    /** 各供应商最近一次审核的日期。 */
    Map<Long, LocalDate> lastAudits(Collection<SupplierChange> list) {
        Set<Long> ids = list.stream().filter(c -> c.getStatus() == SupplierChangeStatus.REAUDIT).map(SupplierChange::getSupplierId).collect(Collectors.toSet());
        Map<Long, LocalDate> out = new HashMap<>();
        if (!ids.isEmpty()) {
            audits.findByPartnerIdIn(ids).forEach(a -> out.merge(a.getPartnerId(), a.getAuditDate(), (x, y) -> x.isAfter(y) ? x : y));
        }
        return out;
    }

    /** 发现变化那天起做过审核就算重新审核过。 */
    static boolean reaudited(SupplierChange c, LocalDate lastAudit) {
        return lastAudit != null && !lastAudit.isBefore(c.getFoundOn());
    }

    private List<SupplierLicense> expired(Long supplierId) {
        LocalDate today = time.today();
        return licenses.findCurrentOf(List.of(supplierId)).stream().filter(l -> l.getExpiresOn() != null && l.getExpiresOn().isBefore(today)).toList();
    }

    private static String expiredText(Partner supplier, SupplierLicense l) {
        return supplier.getName() + " 的" + l.getLicenseType().getLabel() + "（" + l.getLicenseNo() + "）已于 " + l.getExpiresOn() + " 过期";
    }

    private static SupplierContractRule.Contract rule(SupplierContract c) {
        return new SupplierContractRule.Contract(c.getKind(), c.getStatus(), c.getValidFrom(), c.getValidTo(),
                c.getEndedAt() == null ? null : c.getEndedAt().toLocalDate(), terms(c));
    }

    static Set<SupplierContractTerm> terms(SupplierContract c) {
        Set<SupplierContractTerm> out = EnumSet.noneOf(SupplierContractTerm.class);
        if (c.getTerms() != null && !c.getTerms().isBlank()) {
            Arrays.stream(c.getTerms().split(",")).map(SupplierContractTerm::valueOf).forEach(out::add);
        }
        return out;
    }
}
