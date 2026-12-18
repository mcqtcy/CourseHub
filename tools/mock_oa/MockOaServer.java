import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地 mock 外部 OA（仅 JDK HttpServer，无第三方依赖），用于验证 CourseHub 的 outbox 投递、签名与重试。
 *
 * 启动（项目根目录）：
 *   javac -encoding UTF-8 -d build_mockoa tools/mock_oa/MockOaServer.java
 *   java -cp build_mockoa MockOaServer            # 默认端口 18080，密钥 coursehub-oa-secret-2026
 * 可选参数：--port=18080  --secret=coursehub-oa-secret-2026
 *
 * 接口：
 *   POST /oa/enroll-callback  校验 X-Timestamp（±5 分钟）、X-Signature（HMAC-SHA256）、X-Nonce；
 *                             同一 X-Event-Id 重发幂等返回原回执号；响应 {"code":0,"receiptId":"OA-..."}
 *   GET  /oa/receipts         已接收的事件与回执号列表
 *   GET  /oa/_fault?status=500&count=2   接下来 count 次回调返回指定状态码（注入故障，验证退避重试）
 *   POST /oa/_reset           清空回执与故障注入
 */
public class MockOaServer {

    private static final long TOLERANCE_MS = 5 * 60 * 1000L;

    private static String secret = "coursehub-oa-secret-2026";
    // eventId -> receiptId（幂等：重复事件返回同一回执）
    private static final Map<String, String> RECEIPTS = Collections.synchronizedMap(new LinkedHashMap<>());
    private static final AtomicInteger FAULT_STATUS = new AtomicInteger(0);
    private static final AtomicInteger FAULT_REMAIN = new AtomicInteger(0);
    private static final AtomicInteger RECEIVED_COUNT = new AtomicInteger(0);

    public static void main(String[] args) throws Exception {
        int port = 18080;
        for (String a : args) {
            if (a.startsWith("--port=")) port = Integer.parseInt(a.substring(7));
            if (a.startsWith("--secret=")) secret = a.substring(9);
        }
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/oa/enroll-callback", MockOaServer::handleCallback);
        server.createContext("/oa/receipts", MockOaServer::handleReceipts);
        server.createContext("/oa/_fault", MockOaServer::handleFault);
        server.createContext("/oa/_reset", MockOaServer::handleReset);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("Mock OA listening on http://127.0.0.1:" + port + " (secret=" + secret + ")");
    }

    private static void handleCallback(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            respond(ex, 405, "{\"code\":405,\"msg\":\"POST only\"}");
            return;
        }
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String eventId = header(ex, "X-Event-Id");
        String timestamp = header(ex, "X-Timestamp");
        String nonce = header(ex, "X-Nonce");
        String signature = header(ex, "X-Signature");
        if (eventId == null || timestamp == null || nonce == null || signature == null) {
            respond(ex, 400, "{\"code\":400,\"msg\":\"missing signature headers\"}");
            return;
        }
        long ts;
        try {
            ts = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            respond(ex, 400, "{\"code\":400,\"msg\":\"bad timestamp\"}");
            return;
        }
        if (Math.abs(System.currentTimeMillis() - ts) > TOLERANCE_MS) {
            respond(ex, 401, "{\"code\":401,\"msg\":\"timestamp expired\"}");
            return;
        }
        String expected = sign(secret, timestamp.trim(), nonce.trim(), eventId.trim(), body);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            respond(ex, 401, "{\"code\":401,\"msg\":\"bad signature\"}");
            return;
        }
        // 故障注入在签名校验之后：模拟确实送达后服务端临时 5xx/429
        int remain = FAULT_REMAIN.get();
        if (remain > 0 && FAULT_REMAIN.compareAndSet(remain, remain - 1)) {
            int status = FAULT_STATUS.get() > 0 ? FAULT_STATUS.get() : 500;
            respond(ex, status, "{\"code\":" + status + ",\"msg\":\"injected fault\"}");
            return;
        }
        String receipt = RECEIPTS.get(eventId);
        boolean isNew = receipt == null;
        if (isNew) {
            receipt = "OA-" + Long.toString(System.currentTimeMillis(), 36).toUpperCase()
                    + "-" + Integer.toString(RECEIPTS.size() + 1);
            RECEIPTS.put(eventId, receipt);
            RECEIVED_COUNT.incrementAndGet();
        }
        System.out.println("callback accepted event=" + eventId + (isNew ? " (new)" : " (idempotent replay)") + " receipt=" + receipt);
        respond(ex, 200, "{\"code\":0,\"msg\":\"accepted\",\"receiptId\":\"" + receipt + "\"}");
    }

    private static void handleReceipts(HttpExchange ex) throws IOException {
        StringBuilder sb = new StringBuilder("{\"count\":").append(RECEIPTS.size()).append(",\"items\":[");
        boolean first = true;
        synchronized (RECEIPTS) {
            for (Map.Entry<String, String> e : RECEIPTS.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"eventId\":\"").append(esc(e.getKey()))
                        .append("\",\"receiptId\":\"").append(esc(e.getValue())).append("\"}");
            }
        }
        sb.append("]}");
        respond(ex, 200, sb.toString());
    }

    private static void handleFault(HttpExchange ex) throws IOException {
        Map<String, String> q = query(ex);
        int status = parseInt(q.get("status"), 500);
        int count = parseInt(q.get("count"), 1);
        FAULT_STATUS.set(status);
        FAULT_REMAIN.set(Math.max(0, count));
        respond(ex, 200, "{\"code\":0,\"faultStatus\":" + status + ",\"remaining\":" + FAULT_REMAIN.get() + "}");
    }

    private static void handleReset(HttpExchange ex) throws IOException {
        RECEIPTS.clear();
        FAULT_REMAIN.set(0);
        RECEIVED_COUNT.set(0);
        respond(ex, 200, "{\"code\":0,\"msg\":\"reset\"}");
    }

    private static String header(HttpExchange ex, String name) {
        List<String> v = ex.getRequestHeaders().get(name);
        return (v == null || v.isEmpty()) ? null : v.get(0);
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> m = new LinkedHashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null) return m;
        for (String pair : raw.split("&")) {
            int i = pair.indexOf('=');
            String k = i < 0 ? pair : pair.substring(0, i);
            String v = i < 0 ? "" : pair.substring(i + 1);
            m.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return m;
    }

    private static int parseInt(String s, int def) {
        try {
            return s == null ? def : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String sign(String secret, String timestamp, String nonce, String eventId, String payload) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payloadHash = hex(md.digest(payload.getBytes(StandardCharsets.UTF_8)));
            String canonical = timestamp + "\n" + nonce + "\n" + eventId + "\n" + payloadHash;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
