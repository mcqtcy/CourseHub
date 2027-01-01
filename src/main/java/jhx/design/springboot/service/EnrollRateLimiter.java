package jhx.design.springboot.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 选课/退课接口的每学生限流（滑动窗口，纯内存）。
 *
 * 默认每个学生 10 秒内最多 5 次选课或退课请求（选课、退课共用一份额度），超出返回需等待的秒数，
 * 由 Controller 转成 429 提示。防止脚本连续刷选课/退课抢名额、反复触发事务与行锁。
 * 单机内存实现，多实例部署时各实例独立计数；压测等场景可用 ENROLL_RATE_LIMIT_ENABLED=false 关闭。
 */
@Component
public class EnrollRateLimiter {

    private final boolean enabled;
    private final int maxPerWindow;
    private final long windowMillis;

    private final ConcurrentHashMap<Integer, Deque<Long>> hits = new ConcurrentHashMap<Integer, Deque<Long>>();
    private volatile long lastCleanup = 0L;

    public EnrollRateLimiter(@Value("${coursehub.enroll.rate-limit.enabled:true}") boolean enabled,
                             @Value("${coursehub.enroll.rate-limit.max-per-window:5}") int maxPerWindow,
                             @Value("${coursehub.enroll.rate-limit.window-seconds:10}") long windowSeconds) {
        this.enabled = enabled;
        this.maxPerWindow = Math.max(1, maxPerWindow);
        this.windowMillis = Math.max(1L, windowSeconds) * 1000L;
    }

    /** 记一次请求：放行返回 0；超限返回还需等待的秒数（>=1）。 */
    public long tryAcquire(Integer sid) {
        return tryAcquire(sid, System.currentTimeMillis());
    }

    /** 供单测注入时间。 */
    long tryAcquire(Integer sid, long nowMillis) {
        if (!enabled || sid == null) {
            return 0L;
        }
        if (nowMillis - lastCleanup > windowMillis) {
            cleanup(nowMillis);
        }
        Deque<Long> dq = hits.computeIfAbsent(sid, k -> new ArrayDeque<Long>());
        synchronized (dq) {
            while (!dq.isEmpty() && nowMillis - dq.peekFirst() >= windowMillis) {
                dq.pollFirst();
            }
            if (dq.size() >= maxPerWindow) {
                long retryMillis = dq.peekFirst() + windowMillis - nowMillis;
                return Math.max(1L, (retryMillis + 999L) / 1000L);
            }
            dq.addLast(nowMillis);
            return 0L;
        }
    }

    /** 清理窗口内已无有效记录的 key，避免学生 id 多了以后 map 只增不减。 */
    private void cleanup(long nowMillis) {
        lastCleanup = nowMillis;
        Iterator<Map.Entry<Integer, Deque<Long>>> it = hits.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Deque<Long>> e = it.next();
            Deque<Long> dq = e.getValue();
            synchronized (dq) {
                if (dq.isEmpty() || nowMillis - dq.peekLast() >= windowMillis) {
                    it.remove();
                }
            }
        }
    }
}
