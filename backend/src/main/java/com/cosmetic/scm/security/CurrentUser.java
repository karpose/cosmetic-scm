package com.cosmetic.scm.security;

import java.util.Optional;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.BizException;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 取当前登录账号。每次都回库校验，停用的账号即使令牌未过期也会被拒绝。 */
@Component
@RequiredArgsConstructor
public class CurrentUser {

    private final UserRepository users;

    public AppUser get() {
        return find().orElseThrow(() -> new BizException(HttpStatus.UNAUTHORIZED, "账号不存在或已停用，请重新登录"));
    }

    public Optional<AppUser> find() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null) {
            return Optional.empty();
        }
        // 对接调用不是账号：即使有人建了同名账号（integration、finance-api），也不能借它的岗位权限
        if (integrationSystem(auth).isPresent()) {
            return Optional.empty();
        }
        return users.findByUsername(auth.getName()).filter(AppUser::isEnabled);
    }

    /** 记录在单据上的操作人；对接调用记为对应系统（电商 integration、财务 finance-api）；没有登录上下文时（如系统初始化）记为 system。 */
    public String usernameOrSystem() {
        return find().map(AppUser::getUsername)
                .orElseGet(() -> integrationSystem().map(IntegrationSystem::username).orElse("system"));
    }

    public boolean isIntegration() {
        return integrationSystem().isPresent();
    }

    /** 当前请求是哪个外部系统用钥匙调用的；不是对接调用返回空。 */
    public Optional<IntegrationSystem> integrationSystem() {
        return integrationSystem(SecurityContextHolder.getContext().getAuthentication());
    }

    private static Optional<IntegrationSystem> integrationSystem(Authentication auth) {
        if (auth == null || auth.getName() == null) {
            return Optional.empty();
        }
        return auth.getAuthorities().stream()
                .map(a -> IntegrationSystem.fromAuthority(a.getAuthority()))
                .filter(s -> s != null && s.username().equals(auth.getName()))
                .findFirst();
    }

    /** 门户账号所属单位 ID。门户服务的每个查询都按它过滤，保证外部账号只看到本单位的数据。 */
    public Long portalPartnerId() {
        AppUser u = get();
        if (!u.isPortal() || u.getPartnerId() == null) {
            throw new BizException(HttpStatus.FORBIDDEN, "当前账号不是门户账号，或没有绑定所属单位");
        }
        return u.getPartnerId();
    }
}
