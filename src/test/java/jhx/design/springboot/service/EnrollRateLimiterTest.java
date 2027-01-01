package jhx.design.springboot.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EnrollRateLimiterTest {

    @Test
    @DisplayName("窗口内前 N 次放行，第 N+1 次拒绝并返回需等待的秒数")
    void firstNPassThenReject() {
        EnrollRateLimiter r = new EnrollRateLimiter(true, 5, 10);
        long t = 1_000_000L;
        for (int i = 0; i < 5; i++) {
            assertEquals(0L, r.tryAcquire(1, t + i));
        }
        // 第 5 次记录在 t+4；t+5000 再请求时最早一条 (t) 要到 t+10000 才过期
        long wait = r.tryAcquire(1, t + 5000);
        assertEquals(5L, wait);
    }

    @Test
    @DisplayName("最早一条记录滑出窗口后恢复放行")
    void windowSlides() {
        EnrollRateLimiter r = new EnrollRateLimiter(true, 2, 10);
        assertEquals(0L, r.tryAcquire(1, 0));
        assertEquals(0L, r.tryAcquire(1, 1000));
        assertTrue(r.tryAcquire(1, 2000) > 0);
        // 10 秒后第一条已过期，可以再放行一条
        assertEquals(0L, r.tryAcquire(1, 10_000));
        assertTrue(r.tryAcquire(1, 10_500) > 0);
    }

    @Test
    @DisplayName("不同学生互不影响")
    void perStudentIsolation() {
        EnrollRateLimiter r = new EnrollRateLimiter(true, 1, 10);
        assertEquals(0L, r.tryAcquire(1, 0));
        assertTrue(r.tryAcquire(1, 100) > 0);
        assertEquals(0L, r.tryAcquire(2, 100));
    }

    @Test
    @DisplayName("关闭开关或 sid 为空时直接放行")
    void disabledPassesThrough() {
        EnrollRateLimiter off = new EnrollRateLimiter(false, 1, 10);
        for (int i = 0; i < 20; i++) {
            assertEquals(0L, off.tryAcquire(1, i));
        }
        EnrollRateLimiter on = new EnrollRateLimiter(true, 1, 10);
        assertEquals(0L, on.tryAcquire(null, 0));
        assertEquals(0L, on.tryAcquire(null, 0));
    }
}
