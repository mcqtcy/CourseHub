package jhx.design.springboot.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OutboxPolicyTest {

    @Test
    @DisplayName("事件幂等键按审批结果 + 申请单号生成")
    void eventIdFormat() {
        assertEquals("ENROLL_APPROVED:12", OutboxPolicy.eventIdFor("APPROVED", 12));
        assertEquals("ENROLL_REJECTED:7", OutboxPolicy.eventIdFor("REJECTED", 7));
    }

    @Test
    @DisplayName("payload 字段齐全，引号/换行被转义为合法 JSON 字符串")
    void payloadBuildAndEscape() {
        String eventId = "ENROLL_APPROVED:3";
        String payload = OutboxPolicy.buildPayload(eventId, 3, "APPROVED", 1, 9,
                "张教授", "同意\"优先\"\n请尽快", "2026-12-18 12:00:00");
        assertTrue(payload.contains("\"eventId\":\"ENROLL_APPROVED:3\""), payload);
        assertTrue(payload.contains("\"eventType\":\"ENROLL_APPROVED\""), payload);
        assertTrue(payload.contains("\"applyId\":3"), payload);
        assertTrue(payload.contains("\"sid\":1"), payload);
        assertTrue(payload.contains("\"cid\":9"), payload);
        assertTrue(payload.contains("\"status\":\"APPROVED\""), payload);
        assertTrue(payload.contains("\"reviewer\":\"张教授\""), payload);
        assertTrue(payload.contains("\"comment\":\"同意\\\"优先\\\"\\n请尽快\""), payload);
        assertTrue(payload.contains("\"decidedAt\":\"2026-12-18 12:00:00\""), payload);
        assertFalse(payload.contains("\n"), "payload 内不能有裸换行");
        assertEquals("a\\\\b\\\"c", OutboxPolicy.jsonEscape("a\\b\"c"));
        assertEquals("", OutboxPolicy.jsonEscape(null));
    }

    @Test
    @DisplayName("回执号解析：receiptId / receipt_id 都能取，缺失或空响应返回 null")
    void receiptIdExtraction() {
        assertEquals("OA-ABC-1", OutboxPolicy.extractReceiptId("{\"code\":0,\"receiptId\":\"OA-ABC-1\"}"));
        assertEquals("OA-XYZ", OutboxPolicy.extractReceiptId("{ \"receipt_id\" : \"OA-XYZ\" }"));
        assertNull(OutboxPolicy.extractReceiptId("{\"code\":0,\"msg\":\"ok\"}"));
        assertNull(OutboxPolicy.extractReceiptId("not json"));
        assertNull(OutboxPolicy.extractReceiptId(null));
    }

    @Test
    @DisplayName("指数退避：base*2^(n-1)，封顶 max，极大重试次数不溢出")
    void backoffSchedule() {
        assertEquals(5000L, OutboxPolicy.backoffMillis(1, 5000, 300000));
        assertEquals(10000L, OutboxPolicy.backoffMillis(2, 5000, 300000));
        assertEquals(20000L, OutboxPolicy.backoffMillis(3, 5000, 300000));
        assertEquals(80000L, OutboxPolicy.backoffMillis(5, 5000, 300000));
        assertEquals(300000L, OutboxPolicy.backoffMillis(9, 5000, 300000));
        assertEquals(300000L, OutboxPolicy.backoffMillis(100, 5000, 300000));
        assertEquals(1000L, OutboxPolicy.backoffMillis(0, 1000, 8000));
        assertEquals(8000L, OutboxPolicy.backoffMillis(50, 1000, 8000));
    }

    @Test
    @DisplayName("2xx 不算失败；4xx 永久错误直接 DEAD；408/429/5xx 按重试次数判定")
    void deadDecisionByHttpStatus() {
        assertFalse(OutboxPolicy.shouldDead(200, 5, 5));
        assertFalse(OutboxPolicy.shouldDead(204, 5, 5));
        assertTrue(OutboxPolicy.shouldDead(400, 1, 5));
        assertTrue(OutboxPolicy.shouldDead(404, 1, 5));
        assertTrue(OutboxPolicy.shouldDead(422, 1, 5));
        assertFalse(OutboxPolicy.shouldDead(408, 1, 5));
        assertFalse(OutboxPolicy.shouldDead(429, 4, 5));
        assertTrue(OutboxPolicy.shouldDead(429, 5, 5));
        assertFalse(OutboxPolicy.shouldDead(500, 2, 3));
        assertTrue(OutboxPolicy.shouldDead(500, 3, 3));
        assertFalse(OutboxPolicy.shouldDead(503, 1, 3));
        assertTrue(OutboxPolicy.shouldDead(503, 4, 3));
    }

    @Test
    @DisplayName("网络异常（无 HTTP 状态）达到重试上限才 DEAD")
    void deadDecisionForTransportErrors() {
        assertFalse(OutboxPolicy.shouldDead(null, 1, 3));
        assertFalse(OutboxPolicy.shouldDead(null, 2, 3));
        assertTrue(OutboxPolicy.shouldDead(null, 3, 3));
        assertTrue(OutboxPolicy.shouldDead(null, 1, 0));
    }

    @Test
    @DisplayName("错误信息截断为单行，超长加省略号")
    void truncateOneLine() {
        assertEquals("HTTP 500 bad gateway", OutboxPolicy.truncate("HTTP 500\n  bad   gateway", 200));
        String out = OutboxPolicy.truncate("x".repeat(30), 10);
        assertEquals(11, out.length());
        assertTrue(out.endsWith("…"));
        assertEquals("", OutboxPolicy.truncate(null, 10));
    }
}
