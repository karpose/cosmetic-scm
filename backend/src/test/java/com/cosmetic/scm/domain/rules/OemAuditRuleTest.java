package com.cosmetic.scm.domain.rules;

import static com.cosmetic.scm.domain.AuditResult.CONDITIONAL;
import static com.cosmetic.scm.domain.AuditResult.FAIL;
import static com.cosmetic.scm.domain.AuditResult.PASS;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OemAuditRuleTest {

    @Test
    void overallCannotBeBetterThanTheWorsePart() {
        assertThat(OemAuditRule.worse(PASS, PASS)).isEqualTo(PASS);
        assertThat(OemAuditRule.worse(CONDITIONAL, PASS)).isEqualTo(CONDITIONAL);
        assertThat(OemAuditRule.worse(PASS, FAIL)).isEqualTo(FAIL);
        assertThat(OemAuditRule.tooGood(PASS, PASS, CONDITIONAL)).isTrue();
        assertThat(OemAuditRule.tooGood(CONDITIONAL, FAIL, PASS)).isTrue();
        assertThat(OemAuditRule.tooGood(CONDITIONAL, CONDITIONAL, PASS)).isFalse();
        assertThat(OemAuditRule.tooGood(FAIL, PASS, PASS)).isFalse();
    }
}
