package com.cosmetic.scm.security;

import com.cosmetic.scm.common.BizException;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 配方和用量是核心机密，不给销售和只读账号看（2026-12-23 用户确认），对应 {@link Capability#VIEW_FORMULA}。
 * 只为看配方的接口用 {@link #require()} 拒绝；还有别的内容的接口用 {@link #hidden()} 把配方部分去掉，页面照常打开。
 */
public final class FormulaAccess {

    private FormulaAccess() {
    }

    /** 当前登录的人不能看配方。定时任务没有登录身份，不算。 */
    public static boolean hidden() {
        return SecurityContextHolder.getContext().getAuthentication() != null && !Capability.VIEW_FORMULA.granted();
    }

    public static void require() {
        if (!Capability.VIEW_FORMULA.granted()) {
            throw new BizException(HttpStatus.FORBIDDEN, "配方和用量不对销售和只读账号开放");
        }
    }
}
