package jhx.design.springboot.config;

import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.spi.LoggingEvent;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 访问日志异步批量写入。
 *
 * 2026-12-22 压测发现：每个请求在请求线程里新建 JDBC 连接插一条日志，
 * 再叠加 Log4j 1.x AppenderSkeleton 的同步锁，所有请求在访问日志处串行，
 * 并发 50/100/200 时吞吐都卡在 170~210 QPS。
 *
 * 现在 append 只负责解析并入队（有界队列，满了丢弃并计数，避免拖垮业务），
 * 由一个后台线程复用同一条 JDBC 连接、按批提交。访问日志允许在进程异常退出时
 * 丢失极少量尾部数据，换取请求线程不再等待数据库。
 */
public class Log4jDbAppender extends AppenderSkeleton {

    private static final String INSERT_SQL =
            "INSERT INTO t_access_log(username, request_uri, request_method, ip, create_time, trace_id) "
                    + "VALUES(?, ?, ?, ?, ?, ?)";

    private String driver;
    private String url;
    private String username;
    private String password;
    private int batchSize = 100;
    private long flushIntervalMs = 200;
    private int queueCapacity = 20000;

    private boolean driverLoaded = false;
    private volatile boolean closed = false;
    private BlockingQueue<AccessRecord> queue;
    private Thread writer;
    private Connection connection;
    private final AtomicLong dropped = new AtomicLong();

    @Override
    public synchronized void activateOptions() {
        ensureStarted();
    }

    private synchronized void ensureStarted() {
        if (queue != null) return;
        queue = new ArrayBlockingQueue<>(Math.max(1, queueCapacity));
        writer = new Thread(this::writeLoop, "coursehub-access-log-writer");
        writer.setDaemon(true);
        writer.start();
    }

    @Override
    protected void append(LoggingEvent event) {
        String msg = event.getRenderedMessage();
        if (msg == null || !msg.startsWith("access|")) return;

        String[] parts = msg.split("\\|", -1);
        if (parts.length < 5) return;
        String uri = parts[2];
        if (uri.startsWith("/captcha")) return;

        ensureStarted();
        AccessRecord record = new AccessRecord(
                emptyToDefault(parts[1], "anonymous"),
                uri,
                emptyToDefault(parts[3], "GET"),
                emptyToDefault(parts[4], "127.0.0.1"),
                new Timestamp(event.getTimeStamp()),
                parts.length > 5 ? emptyToDefault(parts[5], "") : "");
        if (!queue.offer(record)) {
            dropped.incrementAndGet();
        }
    }

    private void writeLoop() {
        try {
            while (true) {
                AccessRecord first;
                try {
                    first = queue.poll(flushIntervalMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    if (closed) break;
                    continue;
                }
                if (first == null) {
                    if (closed) break;
                    continue;
                }
                List<AccessRecord> batch = new ArrayList<>(batchSize);
                batch.add(first);
                queue.drainTo(batch, Math.max(0, batchSize - 1));
                flushBatch(batch);
            }
            drainRemaining();
        } finally {
            closeConnection();
        }
    }

    private void drainRemaining() {
        List<AccessRecord> batch = new ArrayList<>(batchSize);
        queue.drainTo(batch);
        while (!batch.isEmpty()) {
            flushBatch(batch);
            batch = new ArrayList<>(batchSize);
            queue.drainTo(batch);
        }
    }

    private void flushBatch(List<AccessRecord> batch) {
        if (batch.isEmpty()) return;
        try {
            if (connection == null || connection.isClosed()) {
                connection = openConnection();
            }
            try (PreparedStatement ps = connection.prepareStatement(INSERT_SQL)) {
                for (AccessRecord r : batch) {
                    ps.setString(1, r.user);
                    ps.setString(2, r.uri);
                    ps.setString(3, r.method);
                    ps.setString(4, r.ip);
                    ps.setTimestamp(5, r.time);
                    ps.setString(6, r.traceId);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
        } catch (Exception e) {
            closeConnection();
            if (errorHandler != null) {
                errorHandler.error("写入访问日志失败（本批 " + batch.size() + " 条）: " + e.getMessage());
            }
        }
    }

    private Connection openConnection() throws Exception {
        if (!driverLoaded) {
            Class.forName(driver);
            driverLoaded = true;
        }
        Connection conn = DriverManager.getConnection(url, username, password);
        conn.setAutoCommit(false);
        return conn;
    }

    private void closeConnection() {
        if (connection != null) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
            try {
                connection.close();
            } catch (SQLException ignored) {
            }
            connection = null;
        }
    }

    private static String emptyToDefault(String s, String fallback) {
        return s == null || s.isEmpty() ? fallback : s;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        Thread t = writer;
        if (t != null) {
            t.interrupt();
            try {
                t.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean requiresLayout() {
        return false;
    }

    public void setDriver(String driver) { this.driver = driver; }
    public void setUrl(String url) { this.url = url; }
    public void setUsername(String username) { this.username = username; }
    public void setPassword(String password) { this.password = password; }
    public void setBatchSize(int batchSize) { this.batchSize = Math.max(1, batchSize); }
    public void setFlushIntervalMs(long flushIntervalMs) { this.flushIntervalMs = Math.max(10, flushIntervalMs); }
    public void setQueueCapacity(int queueCapacity) { this.queueCapacity = Math.max(1, queueCapacity); }

    /** 当前因队列满被丢弃的日志条数（供排查用，不参与业务）。 */
    public long getDroppedCount() {
        return dropped.get();
    }

    private static class AccessRecord {
        final String user;
        final String uri;
        final String method;
        final String ip;
        final Timestamp time;
        final String traceId;

        AccessRecord(String user, String uri, String method, String ip, Timestamp time, String traceId) {
            this.user = user;
            this.uri = uri;
            this.method = method;
            this.ip = ip;
            this.time = time;
            this.traceId = traceId;
        }
    }
}