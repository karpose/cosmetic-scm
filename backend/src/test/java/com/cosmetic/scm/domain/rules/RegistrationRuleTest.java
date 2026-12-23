package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import com.cosmetic.scm.domain.rules.RegistrationRule.Filed;
import com.cosmetic.scm.domain.rules.RegistrationRule.State;

import org.junit.jupiter.api.Test;

class RegistrationRuleTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);

    @Test
    void specialProductsNeedACurrentRegistrationToBeProduced() {
        assertThat(RegistrationRule.state(null, true, TODAY)).isEqualTo(State.SPECIAL_PENDING);
        assertThat(RegistrationRule.state(new Filed(true, "国妆特字1", TODAY.minusDays(1)), false, TODAY)).isEqualTo(State.SPECIAL_EXPIRED);
        assertThat(State.SPECIAL_PENDING.blocksProduction()).isTrue();
        assertThat(State.SPECIAL_EXPIRED.blocksProduction()).isTrue();
        // 到期当天还有效；没填到期日的不猜
        assertThat(RegistrationRule.state(new Filed(true, "国妆特字1", TODAY), false, TODAY)).isEqualTo(State.OK);
        assertThat(RegistrationRule.state(new Filed(true, "国妆特字1", null), false, TODAY)).isEqualTo(State.OK);
        // 有有效注册证时，配方变更的登记在办不影响按原配方生产
        assertThat(RegistrationRule.state(new Filed(true, "国妆特字1", TODAY.plusYears(1)), true, TODAY)).isEqualTo(State.OK);
    }

    @Test
    void ordinaryProductsWithoutFilingAreOnlyReminded() {
        assertThat(RegistrationRule.state(null, false, TODAY)).isEqualTo(State.NOT_FILED);
        assertThat(State.NOT_FILED.blocksProduction()).isFalse();
        assertThat(RegistrationRule.state(new Filed(false, "粤G妆网备字1", null), true, TODAY)).isEqualTo(State.OK);
    }
}
