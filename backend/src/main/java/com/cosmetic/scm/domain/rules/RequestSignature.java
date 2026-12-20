package com.cosmetic.scm.domain.rules;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 对接请求签名（HMAC-SHA256），财务系统调用 /api/integration/finance/** 时用。
 * <p>
 * 待签字符串五行，用换行（\n）连接：请求方法（大写）、路径（实际发送的、已编码的路径，不含域名和问号）、
 * 查询串（问号后面原样的部分，没有就是空字符串）、时间戳（Unix 秒）、请求体的 SHA-256（小写十六进制，没有请求体也要算空串的）。
 * 签名 = HMAC-SHA256(签名密钥, 待签字符串)，小写十六进制。
 * <p>
 * 只防篡改和过期重放：时间戳和服务器时间相差超过允许范围的拒绝。窗口内原样重放同一请求，靠回调本身按外部单号幂等兜底，不另存随机数。
 */
public final class RequestSignature {

    private static final HexFormat HEX = HexFormat.of();

    private RequestSignature() {
    }

    public static String canonical(String method, String path, String query, long timestamp, byte[] body) {
        return method.toUpperCase(Locale.ROOT) + "\n" + path + "\n" + (query == null ? "" : query) + "\n"
                + timestamp + "\n" + sha256Hex(body == null ? new byte[0] : body);
    }

    public static String sign(String secret, String method, String path, String query, long timestamp, byte[] body) {
        return hmacHex(secret, canonical(method, path, query, timestamp, body));
    }

    /** 用任意一个在用的签名密钥验证通过即可（轮换时新旧密钥同时配置）。定长比较，不按响应时间泄露信息。 */
    public static boolean verify(List<String> secrets, String method, String path, String query, long timestamp,
                                 byte[] body, String given) {
        if (given == null || given.isBlank() || secrets.isEmpty()) {
            return false;
        }
        byte[] givenBytes = given.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        String canonical = canonical(method, path, query, timestamp, body);
        boolean ok = false;
        for (String secret : secrets) {
            // 每个密钥都算一遍，不提前返回
            ok |= MessageDigest.isEqual(hmacHex(secret, canonical).getBytes(StandardCharsets.US_ASCII), givenBytes);
        }
        return ok;
    }

    /** 时间戳和当前时间相差不超过 maxSkewSeconds（含）。 */
    public static boolean fresh(long timestamp, long nowEpochSeconds, long maxSkewSeconds) {
        return Math.abs(nowEpochSeconds - timestamp) <= maxSkewSeconds;
    }

    /** 解析时间戳请求头；不是整数返回 null。 */
    public static Long parseTimestamp(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String sha256Hex(byte[] data) {
        try {
            return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hmacHex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HEX.formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
