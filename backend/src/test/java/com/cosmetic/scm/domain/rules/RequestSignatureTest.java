package com.cosmetic.scm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

class RequestSignatureTest {

    private static final byte[] BODY = "{\"statementNo\":\"ST-1\",\"amount\":100}".getBytes(StandardCharsets.UTF_8);
    private static final long TS = 1766236800L;

    /** 期望值用 Python 的 hmac / hashlib 独立算出，对接文档里的示例也用这一组。 */
    @Test
    void matchesIndependentlyComputedVectors() {
        assertThat(RequestSignature.canonical("post", "/api/integration/finance/payments", null, TS, BODY))
                .isEqualTo("POST\n/api/integration/finance/payments\n\n1766236800\n"
                        + "94dc11afbf7ea0020e87a1aa46c51f9cd9715ace8db696b8869077b1ab604666");
        assertThat(RequestSignature.sign("secret-1", "POST", "/api/integration/finance/payments", null, TS, BODY))
                .isEqualTo("47959737d67fe6725f304d64d43ea7323debccd74fba6f79486d37e36fd7ae66");
        assertThat(RequestSignature.sign("secret-1", "GET", "/api/integration/finance/vouchers", "pendingOnly=true", TS, null))
                .isEqualTo("ad1fcc60dd5cf33daf44d792b7b02b7e0090944fdb9ebb6eda7b0cb1a1a235d0");
    }

    @Test
    void verifyAcceptsAnyActiveSecretAndUppercaseHex() {
        String sig = RequestSignature.sign("new-secret", "POST", "/p", "", TS, BODY);
        assertThat(RequestSignature.verify(List.of("old-secret", "new-secret"), "POST", "/p", null, TS, BODY, sig)).isTrue();
        assertThat(RequestSignature.verify(List.of("new-secret"), "POST", "/p", null, TS, BODY, sig.toUpperCase())).isTrue();
        assertThat(RequestSignature.verify(List.of("old-secret"), "POST", "/p", null, TS, BODY, sig)).isFalse();
    }

    @Test
    void anyChangedPartBreaksTheSignature() {
        List<String> secrets = List.of("s");
        String sig = RequestSignature.sign("s", "POST", "/p", "a=1", TS, BODY);
        assertThat(RequestSignature.verify(secrets, "POST", "/p", "a=1", TS, BODY, sig)).isTrue();
        assertThat(RequestSignature.verify(secrets, "GET", "/p", "a=1", TS, BODY, sig)).isFalse();
        assertThat(RequestSignature.verify(secrets, "POST", "/q", "a=1", TS, BODY, sig)).isFalse();
        assertThat(RequestSignature.verify(secrets, "POST", "/p", "a=2", TS, BODY, sig)).isFalse();
        assertThat(RequestSignature.verify(secrets, "POST", "/p", "a=1", TS + 1, BODY, sig)).isFalse();
        assertThat(RequestSignature.verify(secrets, "POST", "/p", "a=1", TS, "{}".getBytes(StandardCharsets.UTF_8), sig)).isFalse();
        assertThat(RequestSignature.verify(secrets, "POST", "/p", "a=1", TS, BODY, null)).isFalse();
        assertThat(RequestSignature.verify(List.of(), "POST", "/p", "a=1", TS, BODY, sig)).isFalse();
    }

    @Test
    void freshnessWindowIsInclusive() {
        assertThat(RequestSignature.fresh(1000, 1300, 300)).isTrue();
        assertThat(RequestSignature.fresh(1600, 1300, 300)).isTrue();
        assertThat(RequestSignature.fresh(999, 1300, 300)).isFalse();
        assertThat(RequestSignature.fresh(1601, 1300, 300)).isFalse();
        assertThat(RequestSignature.parseTimestamp(" 1766236800 ")).isEqualTo(TS);
        assertThat(RequestSignature.parseTimestamp("2026-12-20")).isNull();
        assertThat(RequestSignature.parseTimestamp(null)).isNull();
    }
}
