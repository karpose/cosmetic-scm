package com.cosmetic.scm.security;

/**
 * 调用 /api/integration/** 的外部系统。每个系统有自己的钥匙和角色，只能调自己那一段接口：
 * 电商 ERP 的钥匙不能回调付款、回款，财务系统的钥匙也不能推电商订单。
 */
public enum IntegrationSystem {

    /** 电商 ERP：推订单、取消订单、查库存（/api/integration/** 里除财务以外的接口）。 */
    ECOMMERCE("integration", "电商对接", "SCM_ECOMMERCE_API_KEYS"),
    /** 财务系统：拉凭证、回执、付款和回款回调（/api/integration/finance/**），另要请求签名。 */
    FINANCE("finance-api", "财务系统对接", "SCM_FINANCE_API_KEYS");

    public static final String FINANCE_PREFIX = "/api/integration/finance/";

    /** 记在单据和审计上的操作人；电商沿用原来的 integration，已有数据不用改。 */
    private final String username;
    private final String displayName;
    private final String envName;

    IntegrationSystem(String username, String displayName, String envName) {
        this.username = username;
        this.displayName = displayName;
        this.envName = envName;
    }

    public String username() {
        return username;
    }

    public String displayName() {
        return displayName;
    }

    public String envName() {
        return envName;
    }

    /** Spring Security 角色名（不带 ROLE_ 前缀）。 */
    public String role() {
        return "INTEGRATION_" + name();
    }

    public String authority() {
        return "ROLE_" + role();
    }

    /** 按请求路径判断是哪个系统的接口。路径已经过 Spring Security 防火墙（拒绝 //、/./、%2F 这类写法）。 */
    public static IntegrationSystem forPath(String uri) {
        return uri.startsWith(FINANCE_PREFIX) || uri.equals("/api/integration/finance") ? FINANCE : ECOMMERCE;
    }

    public static IntegrationSystem fromAuthority(String authority) {
        for (IntegrationSystem s : values()) {
            if (s.authority().equals(authority)) {
                return s;
            }
        }
        return null;
    }
}
