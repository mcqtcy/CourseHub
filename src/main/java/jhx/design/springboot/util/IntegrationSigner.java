package jhx.design.springboot.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 外部系统集成的签名工具：HMAC-SHA256 + SHA-256 摘要，纯 JDK。
 * 参与签名的规范化串：timestamp \n nonce \n eventId \n sha256Hex(payload)
 */
public final class IntegrationSigner {

    private IntegrationSigner() {
    }

    public static String sha256Hex(String data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest((data == null ? "" : data).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public static String hmacSha256Hex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec((secret == null ? "" : secret).getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));
            return toHex(mac.doFinal((data == null ? "" : data).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 不可用", e);
        }
    }

    /** 规范化签名串。 */
    public static String canonical(String timestamp, String nonce, String eventId, String payload) {
        return timestamp + "\n" + nonce + "\n" + eventId + "\n" + sha256Hex(payload);
    }

    public static String sign(String secret, String timestamp, String nonce, String eventId, String payload) {
        return hmacSha256Hex(secret, canonical(timestamp, nonce, eventId, payload));
    }

    /** 常量时间比较签名，防时序侧信道；任何一项为空都判失败。 */
    public static boolean verify(String secret, String timestamp, String nonce,
                                 String eventId, String payload, String signature) {
        if (secret == null || timestamp == null || nonce == null
                || eventId == null || payload == null || signature == null) {
            return false;
        }
        String expected = sign(secret, timestamp, nonce, eventId, payload);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    /** 时间戳新鲜度校验（毫秒时间戳，容忍 ±toleranceMs），防重放。 */
    public static boolean isTimestampFresh(long timestampMillis, long nowMillis, long toleranceMs) {
        return Math.abs(nowMillis - timestampMillis) <= toleranceMs;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
