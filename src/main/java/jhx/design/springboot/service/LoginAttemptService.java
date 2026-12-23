package jhx.design.springboot.service;

import jhx.design.springboot.mapper.LoginAttemptMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 登录失败计数与锁定：数据落在 MySQL 的 t_login_attempt，
 * 替代原来 UserController 里的内存 ConcurrentHashMap（重启清零、多实例各算各的）。
 */
@Service
public class LoginAttemptService {

    public static final int MAX_FAILS = 5;
    public static final long LOCK_SECONDS = 10 * 60L;

    @Autowired
    private LoginAttemptMapper loginAttemptMapper;

    public LoginAttemptService(LoginAttemptMapper loginAttemptMapper) {
        this.loginAttemptMapper = loginAttemptMapper;
    }

    /** 当前锁定剩余秒数；未锁定或已过期返回 0 */
    public long lockedRemainingSeconds(String username) {
        if (username == null || username.isEmpty()) {
            return 0;
        }
        Map<String, Object> row = loginAttemptMapper.findAttempt(username);
        if (row == null || row.get("lockUntilMs") == null) {
            return 0;
        }
        long lockUntilMs = ((Number) row.get("lockUntilMs")).longValue();
        long remainMs = lockUntilMs - System.currentTimeMillis();
        return remainMs > 0 ? (remainMs + 999) / 1000 : 0;
    }

    /** 记一次登录失败；返回本次结果（是否触发锁定、剩余机会或锁定秒数） */
    public FailureResult recordFailure(String username) {
        loginAttemptMapper.recordFailure(username, MAX_FAILS, LOCK_SECONDS);
        Map<String, Object> row = loginAttemptMapper.findAttempt(username);
        long lockedSeconds = 0;
        if (row != null && row.get("lockUntilMs") != null) {
            long remainMs = ((Number) row.get("lockUntilMs")).longValue() - System.currentTimeMillis();
            if (remainMs > 0) {
                lockedSeconds = (remainMs + 999) / 1000;
            }
        }
        if (lockedSeconds > 0) {
            return FailureResult.locked(lockedSeconds);
        }
        int failCount = 1;
        if (row != null && row.get("failCount") != null) {
            failCount = ((Number) row.get("failCount")).intValue();
        }
        return FailureResult.remaining(Math.max(0, MAX_FAILS - failCount));
    }

    /** 登录成功后清空该账号的失败记录 */
    public void clear(String username) {
        if (username != null && !username.isEmpty()) {
            loginAttemptMapper.clearFailures(username);
        }
    }

    public static class FailureResult {
        private final boolean locked;
        private final int remainingAttempts;
        private final long remainingSeconds;

        private FailureResult(boolean locked, int remainingAttempts, long remainingSeconds) {
            this.locked = locked;
            this.remainingAttempts = remainingAttempts;
            this.remainingSeconds = remainingSeconds;
        }

        public static FailureResult locked(long remainingSeconds) {
            return new FailureResult(true, 0, remainingSeconds);
        }

        public static FailureResult remaining(int remainingAttempts) {
            return new FailureResult(false, remainingAttempts, 0);
        }

        public boolean isLocked() {
            return locked;
        }

        public int getRemainingAttempts() {
            return remainingAttempts;
        }

        public long getRemainingSeconds() {
            return remainingSeconds;
        }
    }
}