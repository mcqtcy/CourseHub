package jhx.design.springboot.experiment;

import jhx.design.springboot.util.RedisCache;

import java.io.PrintStream;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 缓存演示（可独立运行，不依赖 Spring 容器）：
 *   javac -d /tmp src/main/java/jhx/design/springboot/util/RedisCache.java src/main/java/jhx/design/springboot/experiment/RedisCacheDemo.java
 *   java -cp /tmp jhx.design.springboot.experiment.RedisCacheDemo
 * 讲清楚三件事：key 怎么设计、TTL 设多少、缓存未命中如何回源。
 */
public class RedisCacheDemo {
    private static final String KEY = "course:hot:enroll";
    private static final int TTL_SECONDS = 60;

    public static void main(String[] args) throws Exception {
        try {
            System.setOut(new PrintStream(System.out, true, Charset.forName("UTF-8")));
        } catch (Exception ignored) { }
        RedisCache cache = new RedisCache("127.0.0.1", 6379, 2000);
        System.out.println("PING -> " + cache.ping());

        // 先清一次，保证第一次一定是回源
        cache.del(KEY);

        // 第一次：缓存未命中，回源（这里用本地数据模拟 MySQL 查询）
        long t1 = System.currentTimeMillis();
        String hot = load(cache, KEY, TTL_SECONDS);
        System.out.printf("第1次: source=回源(MySQL) 耗时=%dms 数据=%s%n",
                System.currentTimeMillis() - t1, hot);

        // 第二次：直接命中缓存（模拟数据库变慢也能秒回）
        long t2 = System.currentTimeMillis();
        String hit = cache.get(KEY);
        System.out.printf("第2次: source=%s 耗时=%dms 数据=%s%n",
                hit == null ? "回源" : "缓存命中", System.currentTimeMillis() - t2, hit);

        // 演示失效：删掉 key 后再次回源，等价于手动清缓存
        cache.del(KEY);
        System.out.println("已删 key=" + KEY + "，下次查询重新回源");
    }

    /** 缓存旁路模式：命中直接返回，未命中回源并写回缓存 */
    private static String load(RedisCache cache, String key, int ttl) throws Exception {
        String cached = cache.get(key);
        if (cached != null) return cached;
        // 模拟 MySQL 查询 + JSON 序列化
        Thread.sleep(120);
        Map<String, Integer> data = new LinkedHashMap<>();
        data.put("Java程序设计", 86);
        data.put("数据库原理", 74);
        data.put("计算机网络", 63);
        String json = toJson(data);
        cache.setex(key, json, ttl);
        return json;
    }

    private static String toJson(Map<String, Integer> m) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Integer> e : m.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":");
            sb.append('"').append(e.getValue()).append('"');
        }
        return sb.append('}').toString();
    }
}
