package com.cosmetic.scm;

import java.time.Instant;

import com.cosmetic.scm.domain.rules.RequestSignature;
import com.cosmetic.scm.security.IntegrationKeyFilter;

import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 测试里模拟财务系统调用 /api/integration/finance/**：带财务钥匙、时间戳和 HMAC 签名（application-test.yml 里的值）。 */
public final class FinanceApi {

    public static final String KEY = "test-finance-key";
    public static final String HMAC_SECRET = "test-finance-hmac-secret";

    private FinanceApi() {
    }

    public static RequestPostProcessor signed() {
        return signed(KEY, HMAC_SECRET, Instant.now().getEpochSecond());
    }

    public static RequestPostProcessor signed(String key, String secret, long timestamp) {
        return request -> {
            byte[] body = request.getContentAsByteArray();
            request.addHeader(IntegrationKeyFilter.HEADER, key);
            request.addHeader(IntegrationKeyFilter.TIMESTAMP_HEADER, String.valueOf(timestamp));
            request.addHeader(IntegrationKeyFilter.SIGNATURE_HEADER, RequestSignature.sign(secret, request.getMethod(),
                    request.getRequestURI(), request.getQueryString(), timestamp, body));
            return request;
        };
    }
}
