package com.cosmetic.scm.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 对接接口的钥匙和签名密钥。每个系统可以配多把钥匙（英文逗号隔开）：轮换时先把新钥匙加在后面，
 * 对方切换完再删掉旧的，中间不用停接口。没有配钥匙的系统，它那一段接口整体关闭。
 * <p>
 * 启动时检查：同一把钥匙不能同时给两个系统（否则拆开等于没拆）；开了财务接口就必须配签名密钥。
 */
public final class IntegrationKeys {

    private final Map<IntegrationSystem, List<byte[]>> keys = new EnumMap<>(IntegrationSystem.class);
    private final List<String> financeHmacSecrets;

    public IntegrationKeys(String ecommerceKeys, String financeKeys, String financeHmacSecrets) {
        keys.put(IntegrationSystem.ECOMMERCE, split(ecommerceKeys).stream().map(IntegrationKeys::bytes).toList());
        keys.put(IntegrationSystem.FINANCE, split(financeKeys).stream().map(IntegrationKeys::bytes).toList());
        this.financeHmacSecrets = List.copyOf(split(financeHmacSecrets));
        validate();
    }

    private void validate() {
        for (byte[] e : keys.get(IntegrationSystem.ECOMMERCE)) {
            for (byte[] f : keys.get(IntegrationSystem.FINANCE)) {
                if (Arrays.equals(e, f)) {
                    throw new IllegalStateException("电商和财务对接用了同一把钥匙，请给 " + IntegrationSystem.FINANCE.envName()
                            + " 另外生成一个（openssl rand -hex 32）");
                }
            }
        }
        if (enabled(IntegrationSystem.FINANCE) && financeHmacSecrets.isEmpty()) {
            throw new IllegalStateException("开了财务对接（" + IntegrationSystem.FINANCE.envName()
                    + "）就要同时配置签名密钥 SCM_FINANCE_HMAC_SECRETS（openssl rand -hex 32）");
        }
        for (String secret : financeHmacSecrets) {
            for (List<byte[]> list : keys.values()) {
                for (byte[] k : list) {
                    if (Arrays.equals(k, bytes(secret))) {
                        throw new IllegalStateException("签名密钥 SCM_FINANCE_HMAC_SECRETS 不能和对接钥匙相同：钥匙每次请求都会发出去，签名密钥不能");
                    }
                }
            }
        }
    }

    public boolean enabled(IntegrationSystem system) {
        return !keys.get(system).isEmpty();
    }

    /** 和这个系统的任意一把钥匙相同即通过；定长比较，逐把都比，不提前返回。 */
    public boolean matches(IntegrationSystem system, String given) {
        if (given == null) {
            return false;
        }
        byte[] g = bytes(given);
        boolean ok = false;
        for (byte[] k : keys.get(system)) {
            ok |= MessageDigest.isEqual(k, g);
        }
        return ok;
    }

    public List<String> financeHmacSecrets() {
        return financeHmacSecrets;
    }

    static List<String> split(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
