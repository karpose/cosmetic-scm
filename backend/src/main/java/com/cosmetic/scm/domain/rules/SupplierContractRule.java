package com.cosmetic.scm.domain.rules;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.domain.ContractStatus;
import com.cosmetic.scm.domain.SupplierContractKind;
import com.cosmetic.scm.domain.SupplierContractTerm;

/**
 * 向物料供应商采购有没有合同依据（《化妆品生产质量管理规范》第二十八条第一款）：要有一份有效的采购合同，
 * 物料验收标准和双方质量责任可以写在采购合同里，也可以写在同时有效的质量协议里。
 */
public final class SupplierContractRule {

    /** validTo 为空是没有约定结束日期；endedOn 是终止那天。 */
    public record Contract(SupplierContractKind kind, ContractStatus status, LocalDate validFrom, LocalDate validTo, LocalDate endedOn,
                           Set<SupplierContractTerm> terms) {

        private boolean inTerm(LocalDate day) {
            return !validFrom.isAfter(day) && (validTo == null || !validTo.isBefore(day));
        }
    }

    private SupplierContractRule() {
    }

    /** 现在下单缺什么，不缺返回 null。 */
    public static String gapNow(Collection<Contract> contracts, LocalDate today) {
        return gap(contracts.stream().filter(c -> c.status() == ContractStatus.ACTIVE && c.inTerm(today)).toList());
    }

    /** 以前某一天下的单缺什么：后来才终止的合同算，补签的合同也算。 */
    public static String gapOn(Collection<Contract> contracts, LocalDate day) {
        return gap(contracts.stream().filter(c -> c.inTerm(day) && (c.status() == ContractStatus.ACTIVE
                || c.status() == ContractStatus.TERMINATED && !c.endedOn().isBefore(day))).toList());
    }

    private static String gap(List<Contract> valid) {
        if (valid.stream().noneMatch(c -> c.kind() == SupplierContractKind.PURCHASE)) {
            return "没有有效的采购合同";
        }
        Set<SupplierContractTerm> agreed = EnumSet.noneOf(SupplierContractTerm.class);
        valid.forEach(c -> agreed.addAll(c.terms()));
        String missing = Arrays.stream(SupplierContractTerm.values()).filter(t -> !agreed.contains(t)).map(SupplierContractTerm::getLabel)
                .collect(Collectors.joining("、"));
        return missing.isEmpty() ? null : "采购合同和质量协议都没有写明" + missing;
    }
}
