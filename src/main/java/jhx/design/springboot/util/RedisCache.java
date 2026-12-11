package jhx.design.springboot.util;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 轻量 Redis 客户端：只用 JDK Socket 实现 RESP 协议的 SETEX / GET / DEL / PING。
 * 场景：缓存课程选课热度榜这类读多写少、允许短暂过期的数据。
 * 为什么不引入 spring-boot-starter-data-redis：这里只需要三个命令，
 * 用标准库实现便于讲清缓存本身（key 设计、TTL、回源），不增加项目依赖。
 * 生产环境应换成 RedisTemplate / Lettuce（连接池、超时、序列化更完善）。
 */
public class RedisCache {
    private final String host;
    private final int port;
    private final int timeoutMs;

    public RedisCache(String host, int port, int timeoutMs) {
        this.host = host;
        this.port = port;
        this.timeoutMs = timeoutMs;
    }

    /** 写入字符串并设过期秒数；Redis 2.6+ 的 SET key val EX seconds */
    public void setex(String key, String value, int seconds) throws IOException {
        String[] cmd = {"SET", key, value, "EX", String.valueOf(seconds)};
        String reply = send(cmd);
        if (!"OK".equalsIgnoreCase(reply)) {
            throw new IOException("SET 失败: " + reply);
        }
    }

    /** 读取；未命中返回 null */
    public String get(String key) throws IOException {
        String reply = send("GET", key);
        return "$-1".equals(reply) || "nil".equalsIgnoreCase(reply) ? null : reply;
    }

    public Long del(String key) throws IOException {
        String reply = send("DEL", key);
        try {
            return Long.parseLong(reply);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public String ping() throws IOException {
        return send("PING");
    }

    /** 按 RESP 协议编码命令并解析回复；批量回复按字节读，避免中文 UTF-8 字节/字符不等长错位 */
    private String send(String... args) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append('*').append(args.length).append("\r\n");
        for (String a : args) {
            byte[] b = a.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(b.length).append("\r\n").append(a).append("\r\n");
        }
        try (Socket socket = new Socket(host, port)) {
            socket.setSoTimeout(timeoutMs);
            OutputStream out = socket.getOutputStream();
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String first = readLine(in);
            if (first == null) throw new IOException("Redis 无响应");
            if (first.startsWith("$")) {
                int len = Integer.parseInt(first.substring(1));
                if (len == -1) return null;
                byte[] buf = new byte[len];
                int read = 0;
                while (read < len) {
                    int n = in.read(buf, read, len - read);
                    if (n < 0) break;
                    read += n;
                }
                readLine(in); // 吃掉结尾的 \r\n
                return new String(buf, 0, read, StandardCharsets.UTF_8);
            }
            if (first.startsWith("+") || first.startsWith(":")) {
                return first.substring(1);
            }
            if (first.startsWith("-")) {
                throw new IOException("Redis 错误: " + first.substring(1));
            }
            return first;
        }
    }

    /** 按 \r\n 读一行（ASCII 头，用 ISO-8859-1 不会破坏字节） */
    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\r') {
                int next = in.read();
                if (next != '\n') sb.append((char) next);
                break;
            }
            sb.append((char) c);
        }
        return sb.length() == 0 && c == -1 ? null : sb.toString();
    }
}
