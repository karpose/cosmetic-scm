package com.cosmetic.scm.security;

import java.util.Set;

import org.springframework.security.core.context.SecurityContextHolder;

/** 采购和销售分别判断金额权限。 */
public final class PriceAccess {

    private static final Set<String> ROLES = Set.of("ROLE_ADMIN", "ROLE_PURCHASE", "ROLE_FINANCE");

    private static final Set<String> SALES_ROLES = Set.of("ROLE_ADMIN", "ROLE_SALES", "ROLE_FINANCE");

    public static boolean salesAllowed() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> SALES_ROLES.contains(a.getAuthority()));
    }

    private PriceAccess() {
    }

    public static boolean allowed() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> ROLES.contains(a.getAuthority()));
    }
}
