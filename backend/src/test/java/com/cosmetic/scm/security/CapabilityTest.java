package com.cosmetic.scm.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.sales.SalesRecordService;
import com.cosmetic.scm.settlement.SettlementService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class CapabilityTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void grantsOnlyListedRoles(Role role) {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("user", null, "ROLE_" + role.name()));

        for (Capability cap : Capability.values()) {
            Set<Role> allowed = switch (cap) {
                case VIEW_PURCHASE_PRICE -> Set.of(Role.ADMIN, Role.PURCHASE, Role.FINANCE);
                case VIEW_SALES_PRICE -> Set.of(Role.ADMIN, Role.SALES, Role.FINANCE);
                case VIEW_PROFIT_AND_CASH -> Set.of(Role.ADMIN, Role.FINANCE);
                case VIEW_AUDIT -> Set.of(Role.ADMIN, Role.QA, Role.QSO);
                case EXPORT_GOLIVE -> Set.of(Role.ADMIN, Role.MASTER_DATA, Role.QA, Role.QSO, Role.RD, Role.RA);
                case MANAGE_RECORDS -> Set.of(Role.ADMIN, Role.QSO);
                case VIEW_QSO_REPORT -> Set.of(Role.ADMIN, Role.QA, Role.QSO);
                case VIEW_STAFF_FILE -> Set.of(Role.ADMIN, Role.QA, Role.QSO);
                case VIEW_ADVERSE_PERSON -> Set.of(Role.ADMIN, Role.SALES, Role.QA, Role.QSO);
                case VIEW_FORMULA -> Set.of(Role.ADMIN, Role.MASTER_DATA, Role.PURCHASE, Role.WAREHOUSE, Role.PRODUCTION, Role.QA, Role.QSO, Role.RD, Role.RA, Role.FINANCE);
                case VIEW_SUPPLIER_CONTRACT_FILE -> Set.of(Role.ADMIN, Role.PURCHASE, Role.FINANCE, Role.QA, Role.QSO);
                case ADMIN_LEDGER -> Set.of(Role.ADMIN);
            };
            assertThat(cap.granted()).as("%s / %s", cap, role).isEqualTo(allowed.contains(role));
        }
        assertPriceAccessMatchesCapabilities();
    }

    /** 毛利和现金流同时含采购、销售两侧的金额，能看的岗位必须两种价格权限都有。 */
    @Test
    void profitAndCashIsTheIntersectionOfBothPriceCapabilities() {
        Set<String> both = new java.util.HashSet<>(Capability.VIEW_PURCHASE_PRICE.roles());
        both.retainAll(Capability.VIEW_SALES_PRICE.roles());
        assertThat(Capability.VIEW_PROFIT_AND_CASH.roles()).isEqualTo(both);
    }

    @Test
    void noAuthenticationGrantsNothing() {
        SecurityContextHolder.clearContext();
        for (Capability cap : Capability.values()) {
            assertThat(cap.granted()).as(cap.name()).isFalse();
        }
        assertPriceAccessMatchesCapabilities();
    }

    private static void assertPriceAccessMatchesCapabilities() {
        assertThat(PriceAccess.allowed()).isEqualTo(Capability.VIEW_PURCHASE_PRICE.granted());
        boolean sales = Capability.VIEW_SALES_PRICE.granted();
        assertThat(PriceAccess.salesAllowed()).isEqualTo(sales);
        assertThat(SettlementService.arAllowed()).isEqualTo(sales);
        assertThat(SalesRecordService.priceAllowed()).isEqualTo(sales);
    }
}
