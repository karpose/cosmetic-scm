package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.cosmetic.scm.domain.ContractStatus;
import com.cosmetic.scm.domain.SupplierContractKind;
import com.cosmetic.scm.domain.SupplierContractTerm;
import com.cosmetic.scm.domain.rules.SupplierContractRule.Contract;

import org.junit.jupiter.api.Test;

class SupplierContractRuleTest {

    private static final LocalDate DAY = LocalDate.of(2027, 3, 1);
    private static final Set<SupplierContractTerm> ALL = EnumSet.allOf(SupplierContractTerm.class);

    private static Contract active(SupplierContractKind kind, LocalDate from, LocalDate to, Set<SupplierContractTerm> terms) {
        return new Contract(kind, ContractStatus.ACTIVE, from, to, null, terms);
    }

    @Test
    void bothEndsOfTheTermCount() {
        Contract c = active(SupplierContractKind.PURCHASE, DAY, DAY, ALL);
        assertThat(SupplierContractRule.gapNow(List.of(c), DAY)).isNull();
        assertThat(SupplierContractRule.gapNow(List.of(c), DAY.minusDays(1))).isEqualTo("没有有效的采购合同");
        assertThat(SupplierContractRule.gapNow(List.of(c), DAY.plusDays(1))).isEqualTo("没有有效的采购合同");
        assertThat(SupplierContractRule.gapNow(List.of(active(SupplierContractKind.PURCHASE, DAY, null, ALL)), DAY.plusYears(9))).isNull();
    }

    @Test
    void termsMayBeSplitButAPurchaseContractIsNeeded() {
        Contract spec = active(SupplierContractKind.PURCHASE, DAY, null, Set.of(SupplierContractTerm.SPEC));
        Contract quality = active(SupplierContractKind.QUALITY, DAY, null, ALL);
        assertThat(SupplierContractRule.gapNow(List.of(spec), DAY)).isEqualTo("采购合同和质量协议都没有写明双方质量责任");
        assertThat(SupplierContractRule.gapNow(List.of(spec, quality), DAY)).isNull();
        assertThat(SupplierContractRule.gapNow(List.of(quality), DAY)).isEqualTo("没有有效的采购合同");
    }

    @Test
    void terminatedContractOnlyCoversOrdersPlacedBefore() {
        Contract c = new Contract(SupplierContractKind.PURCHASE, ContractStatus.TERMINATED, DAY, null, DAY.plusDays(5), ALL);
        assertThat(SupplierContractRule.gapNow(List.of(c), DAY)).isNotNull();
        assertThat(SupplierContractRule.gapOn(List.of(c), DAY.plusDays(5))).isNull();
        assertThat(SupplierContractRule.gapOn(List.of(c), DAY.plusDays(6))).isNotNull();
    }
}
