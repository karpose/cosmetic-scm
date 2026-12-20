package com.cosmetic.scm.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class IntegrationKeysTest {

    @Test
    void eachSystemOnlyAcceptsItsOwnKeysAndSupportsRotation() {
        IntegrationKeys keys = new IntegrationKeys(" erp-old , erp-new ", "fin-1", "hmac-1");
        assertThat(keys.matches(IntegrationSystem.ECOMMERCE, "erp-old")).isTrue();
        assertThat(keys.matches(IntegrationSystem.ECOMMERCE, "erp-new")).isTrue();
        assertThat(keys.matches(IntegrationSystem.ECOMMERCE, "fin-1")).isFalse();
        assertThat(keys.matches(IntegrationSystem.FINANCE, "fin-1")).isTrue();
        assertThat(keys.matches(IntegrationSystem.FINANCE, "erp-new")).isFalse();
        assertThat(keys.matches(IntegrationSystem.FINANCE, null)).isFalse();
        assertThat(keys.matches(IntegrationSystem.FINANCE, "")).isFalse();
        assertThat(keys.financeHmacSecrets()).containsExactly("hmac-1");
    }

    @Test
    void unconfiguredSystemIsDisabled() {
        IntegrationKeys keys = new IntegrationKeys("erp", "", "");
        assertThat(keys.enabled(IntegrationSystem.ECOMMERCE)).isTrue();
        assertThat(keys.enabled(IntegrationSystem.FINANCE)).isFalse();
        assertThat(keys.matches(IntegrationSystem.FINANCE, "")).isFalse();
        assertThat(new IntegrationKeys(null, null, null).enabled(IntegrationSystem.ECOMMERCE)).isFalse();
    }

    @Test
    void sharedKeyOrMissingSignatureSecretRefusesToStart() {
        assertThatThrownBy(() -> new IntegrationKeys("same,erp", "same", "hmac"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("同一把钥匙");
        assertThatThrownBy(() -> new IntegrationKeys("erp", "fin", " "))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("SCM_FINANCE_HMAC_SECRETS");
        assertThatThrownBy(() -> new IntegrationKeys("erp", "fin", "erp"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("不能和对接钥匙相同");
    }

    @Test
    void pathDecidesSystem() {
        assertThat(IntegrationSystem.forPath("/api/integration/finance/payments")).isEqualTo(IntegrationSystem.FINANCE);
        assertThat(IntegrationSystem.forPath("/api/integration/finance")).isEqualTo(IntegrationSystem.FINANCE);
        assertThat(IntegrationSystem.forPath("/api/integration/financex")).isEqualTo(IntegrationSystem.ECOMMERCE);
        assertThat(IntegrationSystem.forPath("/api/integration/orders")).isEqualTo(IntegrationSystem.ECOMMERCE);
    }
}
