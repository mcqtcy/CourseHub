package jhx.design.springboot.config;

import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.spi.LoggingEvent;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Timestamp;

public class Log4jDbAppender extends AppenderSkeleton {

    private String driver;
    private String url;
    private String username;
    private String password;

    private static boolean driverLoaded = false;

    @Override
    protected void append(LoggingEvent event) {
        String msg = event.getRenderedMessage();
        if (msg == null || !msg.startsWith("access|")) return;

        String[] parts = msg.split("\\|", -1);
        if (parts.length < 6) return;

        String user = parts[1];
        String uri = parts[2];
        String method = parts[3];
        String ip = parts[4];
        if (uri.startsWith("/captcha")) return;

        try {
            if (!driverLoaded) {
                Class.forName(driver);
                driverLoaded = true;
            }
            String sql = "INSERT INTO t_access_log(username, request_uri, request_method, ip, create_time) "
                       + "VALUES(?, ?, ?, ?, ?)";
            try (Connection conn = DriverManager.getConnection(url, username, password);
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, user == null || user.isEmpty() ? "anonymous" : user);
                ps.setString(2, uri);
                ps.setString(3, method == null ? "GET" : method);
                ps.setString(4, ip == null ? "127.0.0.1" : ip);
                ps.setTimestamp(5, new Timestamp(event.getTimeStamp()));
                ps.executeUpdate();
            }
        } catch (Exception e) {
            if (errorHandler != null) {
                errorHandler.error("写入访问日志失败: " + e.getMessage());
            }
        }
    }

    @Override
    public void close() {
    }

    @Override
    public boolean requiresLayout() {
        return false;
    }

    public void setDriver(String driver) { this.driver = driver; }
    public void setUrl(String url) { this.url = url; }
    public void setUsername(String username) { this.username = username; }
    public void setPassword(String password) { this.password = password; }
}
