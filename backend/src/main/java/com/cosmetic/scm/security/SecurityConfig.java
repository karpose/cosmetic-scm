package com.cosmetic.scm.security;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.http.HttpServletResponse;

import com.cosmetic.scm.domain.Role;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 无状态 JWT 认证：登录换取令牌，角色每次从数据库读（见 {@link DbJwtAuthenticationConverter}），接口用 @PreAuthorize 按角色控制。
 * URL 层再划一道边界：门户账号只能访问自己的 /api/portal/**；其余业务接口只对内部角色开放；
 * /api/integration/** 走 X-Api-Key（{@link IntegrationKeyFilter}），不接受用户令牌；电商和财务各用各的钥匙和角色，
 * 过滤器按路径认钥匙，这里再按路径认角色，两道都要过。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecretKey jwtSecretKey(@Value("${scm.jwt.secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("scm.jwt.secret 至少需要 32 个字节，请设置环境变量 SCM_JWT_SECRET");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSecretKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSecretKey));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSecretKey) {
        return NimbusJwtDecoder.withSecretKey(jwtSecretKey).macAlgorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    IntegrationKeys integrationKeys(@Value("${scm.integration.ecommerce-api-keys:}") String ecommerceKeys,
                                    @Value("${scm.integration.finance-api-keys:}") String financeKeys,
                                    @Value("${scm.integration.finance-hmac-secrets:}") String financeHmacSecrets,
                                    @Value("${SCM_INTEGRATION_API_KEY:}") String legacyKey) {
        if (!legacyKey.isBlank()) {
            log.warn("SCM_INTEGRATION_API_KEY 已改名为 SCM_ECOMMERCE_API_KEYS，现在只用于电商接口；"
                    + "财务接口要另配 SCM_FINANCE_API_KEYS 和 SCM_FINANCE_HMAC_SECRETS");
        }
        return new IntegrationKeys(ecommerceKeys, financeKeys, financeHmacSecrets);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** 内部岗位角色；门户角色（OEM_PORTAL、DEALER）不在其中。 */
    static final String[] INTERNAL_ROLES = Arrays.stream(Role.values()).filter(r -> !r.isPortal())
            .map(Enum::name).toArray(String[]::new);

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, IntegrationKeys integrationKeys,
                                            UserRepository users, @Value("${scm.timezone:Asia/Shanghai}") String timezone)
            throws Exception {
        DbJwtAuthenticationConverter converter = new DbJwtAuthenticationConverter(users, java.time.ZoneId.of(timezone));

        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/login", "/api/health", "/api/public/**").permitAll()
                        .requestMatchers("/api/auth/**").authenticated()
                        .requestMatchers("/api/integration/finance/**").hasRole(IntegrationSystem.FINANCE.role())
                        .requestMatchers("/api/integration/**").hasRole(IntegrationSystem.ECOMMERCE.role())
                        .requestMatchers("/api/portal/oem/**").hasRole(Role.OEM_PORTAL.name())
                        .requestMatchers("/api/portal/dealer/**").hasRole(Role.DEALER.name())
                        .requestMatchers("/api/portal/supplier/**").hasRole(Role.SUPPLIER_PORTAL.name())
                        .requestMatchers("/api/**").hasAnyRole(INTERNAL_ROLES)
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e.accessDeniedHandler((req, resp, ex) -> {
                    resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    resp.setContentType("application/json;charset=UTF-8");
                    resp.getWriter().write("{\"message\":\"你的账号没有访问此功能的权限\"}");
                }))
                .addFilterBefore(new IntegrationKeyFilter(integrationKeys, Clock.systemUTC()), BearerTokenAuthenticationFilter.class)
                .oauth2ResourceServer(rs -> rs.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)));
        return http.build();
    }
}
