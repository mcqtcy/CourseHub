package jhx.design.springboot.service;

import jhx.design.springboot.entity.IntegrationOutbox;
import jhx.design.springboot.mapper.IntegrationOutboxMapper;
import jhx.design.springboot.util.IntegrationSigner;
import jhx.design.springboot.util.OutboxPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * outbox 投递器：定时扫 PENDING 且到期的记录，按题目要求的签名协议 POST 给外部 OA。
 * 2xx 记 SENT + 回执号；408/429/5xx/网络异常指数退避重试，超上限转 DEAD；其余 4xx 直接 DEAD。
 */
@Component
public class OutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    @Value("${coursehub.integration.oa-url:http://127.0.0.1:18080/oa/enroll-callback}")
    private String oaUrl;
    @Value("${coursehub.integration.secret:coursehub-oa-secret-2026}")
    private String secret;
    @Value("${coursehub.outbox.enabled:true}")
    private boolean enabled;
    @Value("${coursehub.outbox.base-delay-ms:5000}")
    private long baseDelayMs;
    @Value("${coursehub.outbox.max-delay-ms:300000}")
    private long maxDelayMs;
    @Value("${coursehub.outbox.max-retries:5}")
    private int maxRetries;
    @Value("${coursehub.outbox.batch-size:20}")
    private int batchSize;

    @Autowired
    private IntegrationOutboxMapper outboxMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    @Scheduled(fixedDelayString = "${coursehub.outbox.poll-ms:3000}",
            initialDelayString = "${coursehub.outbox.initial-delay-ms:8000}")
    public void poll() {
        try {
            dispatchDue();
        } catch (Exception e) {
            log.warn("[outbox] 定时投递异常：{}", e.getMessage());
        }
    }

    /** 立即投递一批到期记录，返回本轮处理条数（对账页「立即推送」也会调用）。 */
    public int dispatchDue() {
        if (!enabled) {
            return 0;
        }
        List<IntegrationOutbox> due = outboxMapper.findDue(new Date(), Math.max(1, batchSize));
        int processed = 0;
        for (IntegrationOutbox o : due) {
            dispatchOne(o);
            processed++;
        }
        return processed;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 投递单条记录，返回 SENT / RETRY / DEAD。 */
    public String dispatchOne(IntegrationOutbox o) {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String signature = IntegrationSigner.sign(secret, timestamp, nonce, o.getEventId(), o.getPayload());
        int retriesAfter = (o.getRetryCount() == null ? 0 : o.getRetryCount()) + 1;

        HttpRequest request = HttpRequest.newBuilder(URI.create(oaUrl))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("X-Event-Id", o.getEventId())
                .header("X-Timestamp", timestamp)
                .header("X-Nonce", nonce)
                .header("X-Signature", signature)
                .POST(HttpRequest.BodyPublishers.ofString(o.getPayload(), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> resp = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int code = resp.statusCode();
            if (code >= 200 && code < 300) {
                String receiptId = OutboxPolicy.extractReceiptId(resp.body());
                outboxMapper.markSent(o.getId(), code, receiptId);
                log.info("[outbox] 事件 {} 投递成功，回执 {}", o.getEventId(), receiptId);
                return OutboxPolicy.STATUS_SENT;
            }
            String error = OutboxPolicy.truncate("HTTP " + code + " " + resp.body(), 200);
            if (OutboxPolicy.shouldDead(code, retriesAfter, maxRetries)) {
                outboxMapper.markDead(o.getId(), retriesAfter, code, error);
                log.warn("[outbox] 事件 {} 转 DEAD：{}", o.getEventId(), error);
                return OutboxPolicy.STATUS_DEAD;
            }
            scheduleRetry(o, retriesAfter, code, error);
            return "RETRY";
        } catch (Exception e) {
            String error = OutboxPolicy.truncate(e.getClass().getSimpleName() + ": " + e.getMessage(), 200);
            if (OutboxPolicy.shouldDead(null, retriesAfter, maxRetries)) {
                outboxMapper.markDead(o.getId(), retriesAfter, null, error);
                log.warn("[outbox] 事件 {} 重试耗尽转 DEAD：{}", o.getEventId(), error);
                return OutboxPolicy.STATUS_DEAD;
            }
            scheduleRetry(o, retriesAfter, null, error);
            return "RETRY";
        }
    }

    private void scheduleRetry(IntegrationOutbox o, int retriesAfter, Integer httpStatus, String error) {
        long delay = OutboxPolicy.backoffMillis(retriesAfter, baseDelayMs, maxDelayMs);
        Date next = new Date(System.currentTimeMillis() + delay);
        outboxMapper.markRetry(o.getId(), retriesAfter, next, httpStatus, error);
        log.info("[outbox] 事件 {} 第 {} 次失败，{}ms 后重试：{}", o.getEventId(), retriesAfter, delay, error);
    }
}
