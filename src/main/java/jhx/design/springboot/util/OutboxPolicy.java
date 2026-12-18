package jhx.design.springboot.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 集成 outbox 的纯策略：事件幂等键、回调 payload、退避延迟、失败判定、回执提取。
 */
public final class OutboxPolicy {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SENT = "SENT";
    public static final String STATUS_DEAD = "DEAD";

    private static final Pattern RECEIPT_PATTERN =
            Pattern.compile("\"receipt_?[Ii]d\"\\s*:\\s*\"([^\"]+)\"");

    private OutboxPolicy() {
    }

    /** 幂等键：同一申请单的同一种审批结果只产生一个事件。 */
    public static String eventIdFor(String toStatus, int applyId) {
        return "ENROLL_" + toStatus + ":" + applyId;
    }

    public static String jsonEscape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    /** 拼审批结果回调 JSON（字段顺序固定，便于对账与测试）。 */
    public static String buildPayload(String eventId, int applyId, String status,
                                      int sid, int cid, String reviewer, String comment, String decidedAt) {
        return "{"
                + "\"eventId\":\"" + jsonEscape(eventId) + "\","
                + "\"eventType\":\"ENROLL_" + jsonEscape(status) + "\","
                + "\"applyId\":" + applyId + ","
                + "\"sid\":" + sid + ","
                + "\"cid\":" + cid + ","
                + "\"status\":\"" + jsonEscape(status) + "\","
                + "\"reviewer\":\"" + jsonEscape(reviewer) + "\","
                + "\"comment\":\"" + jsonEscape(comment) + "\","
                + "\"decidedAt\":\"" + jsonEscape(decidedAt) + "\""
                + "}";
    }

    /** 指数退避：第 n 次失败后延迟 base * 2^(n-1)，封顶 max，防溢出。 */
    public static long backoffMillis(int retryCount, long baseMs, long maxMs) {
        long base = Math.max(1L, baseMs);
        long cap = Math.max(base, maxMs);
        int shift = Math.max(0, Math.min(retryCount - 1, 20));
        long delay = base << shift;
        if (delay < 0 || delay > cap) return cap;
        return delay;
    }

    /**
     * 是否转入 DEAD（不再自动重试）：
     * 4xx（408/429 除外）属于永久错误直接 DEAD；
     * 408/429/5xx/网络异常按重试次数，达到上限转 DEAD；
     * httpStatus 为 null 表示连接失败/超时等传输异常。
     */
    public static boolean shouldDead(Integer httpStatus, int retriesAfter, int maxRetries) {
        int max = Math.max(1, maxRetries);
        if (httpStatus != null) {
            int code = httpStatus;
            if (code >= 200 && code < 300) return false;
            boolean retryable = code == 408 || code == 429 || code >= 500;
            if (!retryable) return code >= 400;
        }
        return retriesAfter >= max;
    }

    /** 从回调响应里取回执号，取不到返回 null。 */
    public static String extractReceiptId(String responseBody) {
        if (responseBody == null) return null;
        Matcher m = RECEIPT_PATTERN.matcher(responseBody);
        return m.find() ? m.group(1) : null;
    }

    public static String truncate(String s, int maxLen) {
        if (s == null) return "";
        String oneLine = s.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= maxLen ? oneLine : oneLine.substring(0, maxLen) + "…";
    }
}
