package com.cosmetic.scm.security;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import com.cosmetic.scm.domain.rules.RequestSignature;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 外部系统调用 /api/integration/** 时用请求头 X-Api-Key 认证，按路径分系统：/api/integration/finance/** 只认财务系统的钥匙，
 * 其余只认电商 ERP 的钥匙，通过后以对应系统的角色继续（见 {@link IntegrationSystem}）。财务接口还要 HMAC 签名
 * （X-Timestamp、X-Signature，算法见 {@link RequestSignature}）：付款、回款回调会核销应付应收，钥匙泄露也不能直接伪造。
 * 没配钥匙的系统那一段接口整体关闭。只在 SecurityConfig 里手动挂进过滤链，不注册成 Bean，避免被容器重复执行。
 */
public class IntegrationKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Api-Key";
    public static final String TIMESTAMP_HEADER = "X-Timestamp";
    public static final String SIGNATURE_HEADER = "X-Signature";
    /** 时间戳和服务器时间最多差多少秒。 */
    public static final long MAX_SKEW_SECONDS = 300;
    /** 签名要读完整个请求体，限制大小；财务回调都是几百字节的 JSON。 */
    static final int MAX_SIGNED_BODY = 1024 * 1024;

    private final IntegrationKeys keys;
    private final Clock clock;

    public IntegrationKeyFilter(IntegrationKeys keys, Clock clock) {
        this.keys = keys;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/integration/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        IntegrationSystem system = IntegrationSystem.forPath(request.getRequestURI());
        if (!keys.enabled(system)) {
            reject(response, HttpServletResponse.SC_FORBIDDEN,
                    system.displayName() + "接口未启用：服务器没有配置 " + system.envName());
            return;
        }
        if (!keys.matches(system, request.getHeader(HEADER))) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "缺少或错误的 " + HEADER
                    + (system == IntegrationSystem.FINANCE ? "（财务接口只认财务系统的钥匙）" : ""));
            return;
        }
        HttpServletRequest forward = request;
        if (system == IntegrationSystem.FINANCE) {
            Long ts = RequestSignature.parseTimestamp(request.getHeader(TIMESTAMP_HEADER));
            if (ts == null) {
                reject(response, HttpServletResponse.SC_UNAUTHORIZED, "缺少或错误的 " + TIMESTAMP_HEADER + "（Unix 秒）");
                return;
            }
            if (!RequestSignature.fresh(ts, clock.instant().getEpochSecond(), MAX_SKEW_SECONDS)) {
                reject(response, HttpServletResponse.SC_UNAUTHORIZED,
                        TIMESTAMP_HEADER + " 和服务器时间相差超过 " + MAX_SKEW_SECONDS + " 秒，请校准对方服务器时间后重发");
                return;
            }
            byte[] body = request.getInputStream().readNBytes(MAX_SIGNED_BODY + 1);
            if (body.length > MAX_SIGNED_BODY) {
                reject(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "请求体超过 1 MB");
                return;
            }
            if (!RequestSignature.verify(keys.financeHmacSecrets(), request.getMethod(), request.getRequestURI(),
                    request.getQueryString(), ts, body, request.getHeader(SIGNATURE_HEADER))) {
                reject(response, HttpServletResponse.SC_UNAUTHORIZED, "缺少或错误的 " + SIGNATURE_HEADER);
                return;
            }
            forward = new CachedBodyRequest(request, body);
        }
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(system.username(), null,
                List.of(new SimpleGrantedAuthority(system.authority()))));
        try {
            chain.doFilter(forward, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    /** 签名时已经读完请求体，后面的控制器从这份副本读。 */
    static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String enc = getCharacterEncoding();
            Charset cs = enc == null ? StandardCharsets.UTF_8 : Charset.forName(enc);
            return new BufferedReader(new InputStreamReader(getInputStream(), cs));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
