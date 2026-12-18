package jhx.design.springboot.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IntegrationSignerTest {

    @Test
    @DisplayName("SHA-256 与 HMAC-SHA256 对照公开向量")
    void knownVectors() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                IntegrationSigner.sha256Hex("abc"));
        // RFC 4231 Test Case 2
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
                IntegrationSigner.hmacSha256Hex("Jefe", "what do ya want for nothing?"));
    }

    @Test
    @DisplayName("签名串拼接顺序固定：timestamp\\nnonce\\neventId\\nsha256(payload)")
    void canonicalFormat() {
        String payload = "{\"a\":1}";
        String expected = "1700000000000\nabc123\nENROLL_APPROVED:9\n" + IntegrationSigner.sha256Hex(payload);
        assertEquals(expected, IntegrationSigner.canonical("1700000000000", "abc123", "ENROLL_APPROVED:9", payload));
    }

    @Test
    @DisplayName("sign 输出 64 位小写十六进制，且对同一输入稳定")
    void signStable() {
        String s1 = IntegrationSigner.sign("secret", "1700000000000", "n1", "ENROLL_APPROVED:1", "{\"x\":1}");
        String s2 = IntegrationSigner.sign("secret", "1700000000000", "n1", "ENROLL_APPROVED:1", "{\"x\":1}");
        assertEquals(s1, s2);
        assertTrue(s1.matches("[0-9a-f]{64}"), s1);
    }

    @Test
    @DisplayName("verify：原样通过；篡改 payload/eventId/nonce/时间戳/密钥/签名都失败")
    void verifyDetectsTampering() {
        String secret = "s3cr3t";
        String ts = "1700000000000";
        String nonce = "N0123456789";
        String eventId = "ENROLL_APPROVED:12";
        String payload = "{\"applyId\":12,\"status\":\"APPROVED\"}";
        String sig = IntegrationSigner.sign(secret, ts, nonce, eventId, payload);
        assertTrue(IntegrationSigner.verify(secret, ts, nonce, eventId, payload, sig));
        assertTrue(IntegrationSigner.verify(secret, ts, nonce, eventId, payload, " " + sig.toUpperCase() + " "));
        assertFalse(IntegrationSigner.verify(secret, ts, nonce, eventId, payload + " ", sig));
        assertFalse(IntegrationSigner.verify(secret, ts, nonce, "ENROLL_APPROVED:13", payload, sig));
        assertFalse(IntegrationSigner.verify(secret, ts, nonce + "x", eventId, payload, sig));
        assertFalse(IntegrationSigner.verify(secret, "1700000000001", nonce, eventId, payload, sig));
        assertFalse(IntegrationSigner.verify("other", ts, nonce, eventId, payload, sig));
        assertFalse(IntegrationSigner.verify(secret, ts, nonce, eventId, payload, sig.substring(1)));
    }

    @Test
    @DisplayName("verify：任一签名材料缺失直接失败，不抛异常")
    void verifyRejectsMissingInputs() {
        assertFalse(IntegrationSigner.verify(null, "1", "n", "e", "p", "sig"));
        assertFalse(IntegrationSigner.verify("s", null, "n", "e", "p", "sig"));
        assertFalse(IntegrationSigner.verify("s", "1", null, "e", "p", "sig"));
        assertFalse(IntegrationSigner.verify("s", "1", "n", null, "p", "sig"));
        assertFalse(IntegrationSigner.verify("s", "1", "n", "e", null, "sig"));
        assertFalse(IntegrationSigner.verify("s", "1", "n", "e", "p", null));
    }

    @Test
    @DisplayName("时间戳新鲜度：±5 分钟内通过，超出拒绝")
    void timestampFreshness() {
        long now = 1_700_000_000_000L;
        assertTrue(IntegrationSigner.isTimestampFresh(now, now, 300_000));
        assertTrue(IntegrationSigner.isTimestampFresh(now - 300_000, now, 300_000));
        assertTrue(IntegrationSigner.isTimestampFresh(now + 300_000, now, 300_000));
        assertFalse(IntegrationSigner.isTimestampFresh(now - 300_001, now, 300_000));
        assertFalse(IntegrationSigner.isTimestampFresh(now + 300_001, now, 300_000));
    }
}
