package com.cosmetic.scm.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DeploymentSecretsCheckTest {

    @Test
    void placeholdersFromEnvExampleAreRejected() {
        assertThat(DeploymentSecretsCheck.problems("请改成至少32位的随机字符串", "请改成强密码", "请改成初始管理员密码"))
                .containsExactly("SCM_JWT_SECRET", "SCM_DB_PASSWORD", "SCM_ADMIN_PASSWORD");
    }

    @Test
    void developmentDefaultsAreRejected() {
        assertThat(DeploymentSecretsCheck.problems("dev-only-secret-please-change-0123456789ab", "x9", "Admin@123456"))
                .containsExactly("SCM_JWT_SECRET", "SCM_ADMIN_PASSWORD");
    }

    @Test
    void realValuesPass() {
        assertThat(DeploymentSecretsCheck.problems("k3j4h5k3j4h5k3j4h5k3j4h5k3j4h5k3j4h5", "db-Pw-9", "Adm1n#Strong")).isEmpty();
    }

    @Test
    void integrationKeysMustBeLongAndNotDevValues() {
        String good = "8f2c4b6e0a1d3f5b7c9e2a4d6f8b0c2e4a6d8f0b";
        assertThat(DeploymentSecretsCheck.integrationProblems("", "", "")).isEmpty();
        assertThat(DeploymentSecretsCheck.integrationProblems(good, good + "1", good + "2")).isEmpty();
        // 轮换期间两把都要够强
        assertThat(DeploymentSecretsCheck.integrationProblems(good + ",short", "dev-finance-key", "test-" + good))
                .hasSize(3);
    }
}
