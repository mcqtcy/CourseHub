package jhx.design.springboot.experiment;

import jhx.design.springboot.util.RedisCache;

import java.io.PrintStream;
import java.nio.charset.Charset;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Redis 缓存三问题对比实验：穿透 / 击穿 / 雪崩。
 * 接在 RedisCacheDemo（缓存旁路）之后的第二课，同一个「课程热度榜」场景。
 * 纯 JDK 标准库，零第三方依赖，只新建本文件，不改 RedisCache.java / RedisCacheDemo.java。
 *
 * 运行（在项目根目录）：
 *   javac -encoding UTF-8 -d /tmp/coursehub-guard src/main/java/jhx/design/springboot/util/RedisCache.java src/main/java/jhx/design/springboot/experiment/RedisGuardDemo.java
 *   java -Dfile.encoding=UTF-8 -cp /tmp/coursehub-guard jhx.design.springboot.experiment.RedisGuardDemo
 *
 * 边界（面试必须说清，别当生产实现讲）：
 *   - 布隆过滤器用 BitSet 手写，生产用 RedisBloom / Guava BloomFilter；
 *   - 击穿锁这里是进程内 ReentrantLock，多实例部署要换 Redis SETNX / Redisson；
 *   - 缓存层用 JDK Map 模拟，真实环境就是 RedisCache 的 setex/get（RESP 客户端已现成）。
 * 这三个实验的价值是量化「不防护会怎样、防护后差多少」，不是造轮子替代中间件。
 */
public class RedisGuardDemo {

    /** 手写布隆过滤器：BitSet + 三个不同种子的 FNV-1a 哈希 */
    static class BloomFilter {
        private final BitSet bits;
        private final int size;
        private final int[] seeds = {0x811c9dc5, 0x9e3779b9, 0x85ebca6b};

        BloomFilter(int expected, double fpp) {
            // 标准公式：m = -n*ln(p) / (ln2)^2
            size = (int) Math.ceil(-expected * Math.log(fpp) / (Math.log(2) * Math.log(2))) + 1;
            bits = new BitSet(size);
        }

        private int hash(String s, int seed) {
            int h = seed;
            for (int i = 0; i < s.length(); i++) {
                h ^= s.charAt(i);
                h *= 0x01000193; // FNV prime
            }
            return (h & 0x7fffffff) % size;
        }

        void add(String s) {
            for (int seed : seeds) bits.set(hash(s, seed));
        }

        /** false = 一定不存在；true = 可能存在（有误判） */
        boolean mightContain(String s) {
            for (int seed : seeds) if (!bits.get(hash(s, seed))) return false;
            return true;
        }
    }

    public static void main(String[] args) throws Exception {
        try {
            System.setOut(new PrintStream(System.out, true, Charset.forName("UTF-8")));
        } catch (Exception ignored) { }

        System.out.println("=== Redis 缓存三问题对比实验（纯 JDK，零依赖）===");
        pingOptional();
        scene1();
        scene2();
        scene3();
        System.out.println("\n边界：布隆=BitSet手写(生产用RedisBloom)；击穿锁=进程内(多实例换SETNX)；缓存层=JDK Map模拟(真实用RedisCache)。");
    }

    /** 能连上就打个招呼，连不上不影响实验：核心数字用本地模拟，保证任何环境可复现 */
    private static void pingOptional() {
        try {
            RedisCache cache = new RedisCache("127.0.0.1", 6379, 500);
            System.out.println("Redis PING -> " + cache.ping());
        } catch (Exception e) {
            System.out.println("Redis 未启动，本次用 JDK Map 模拟缓存层（不影响三个问题的量化）");
        }
    }

    /** 场景一：缓存穿透——查数据库里根本不存在的课程ID，缓存永远不命中 */
    private static void scene1() {
        System.out.println("\n[场景1] 缓存穿透：10000 次查询里 9000 次是不存在的课程ID");
        int validCount = 100, fakeCount = 9000, total = 10000;

        BloomFilter bf = new BloomFilter(validCount, 0.01);
        Set<String> valid = new HashSet<>();
        for (int i = 1; i <= validCount; i++) {
            String key = "course:" + i;
            valid.add(key);
            bf.add(key); // 初始化时把存在的 key 灌进布隆过滤器
        }

        int noGuard = 0, withGuard = 0;
        for (int i = 0; i < total; i++) {
            String key = i < fakeCount ? "course:fake:" + i : "course:" + (1 + i % validCount);
            if (!valid.contains(key)) {
                noGuard++; // 没有布隆：伪造 key 每次都打到数据库
                if (bf.mightContain(key)) withGuard++; // 有布隆：只有误判的才漏过去
            }
        }
        System.out.printf("无布隆过滤器：回源 %d 次，按 2ms/次折算约 %dms%n", noGuard, noGuard * 2);
        System.out.printf("有布隆过滤器：回源 %d 次（误判穿透），折算约 %dms，拦截率 %.2f%%%n",
                withGuard, withGuard * 2, 100.0 * (noGuard - withGuard) / noGuard);
    }

    /** 场景二：缓存击穿——热点 key 过期瞬间，大量并发同时回源 */
    private static void scene2() throws Exception {
        System.out.println("\n[场景2] 缓存击穿：热点 key 刚过期，200 个线程同时来查");
        final String key = "course:hot:enroll";
        final int threads = 200;

        // 无锁：每个线程发现未命中就各自回源
        Map<String, String> cache1 = new ConcurrentHashMap<>();
        AtomicInteger miss1 = new AtomicInteger();
        runConcurrent(threads, () -> {
            if (cache1.get(key) == null) {
                miss1.incrementAndGet();
                Thread.sleep(5); // 模拟 MySQL 查询
                cache1.put(key, "hot-data");
            }
        });
        System.out.println("无锁：回源 " + miss1.get() + " 次");

        // 有锁：只放一个线程回源，其余等锁后二次检查直接读缓存
        Map<String, String> cache2 = new ConcurrentHashMap<>();
        AtomicInteger miss2 = new AtomicInteger();
        ReentrantLock lock = new ReentrantLock();
        runConcurrent(threads, () -> {
            if (cache2.get(key) == null) {
                lock.lock();
                try {
                    if (cache2.get(key) == null) { // double-check，拿到锁再确认一次
                        miss2.incrementAndGet();
                        Thread.sleep(5);
                        cache2.put(key, "hot-data");
                    }
                } finally {
                    lock.unlock();
                }
            }
        });
        System.out.println("有锁：回源 " + miss2.get() + " 次（double-check + 进程内互斥）");
    }

    private static void runConcurrent(int n, GuardTask task) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(n);
        for (int i = 0; i < n; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    task.run();
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        done.await();
    }

    interface GuardTask {
        void run() throws Exception;
    }

    /** 场景三：缓存雪崩——一批 key 设了同样的 TTL，同一秒集体过期 */
    private static void scene3() {
        System.out.println("\n[场景3] 缓存雪崩：100 个热点 key 的过期时间分布");
        int n = 100, baseTtl = 60;
        int[] fixed = new int[200];
        int[] jitter = new int[200];
        Random rnd = new Random(42); // 固定种子，结果可复现

        for (int i = 0; i < n; i++) {
            fixed[baseTtl]++;                       // 固定 TTL：全挤在第 60 秒
            jitter[baseTtl + rnd.nextInt(60)]++;    // 随机 TTL：打散到 60~119 秒
        }
        int peakFixed = max(fixed);
        int peakJitter = max(jitter);
        int spreadFixed = countNonZero(fixed);
        int spreadJitter = countNonZero(jitter);
        System.out.printf("固定 TTL=60s：峰值 %d 个 key 同一秒过期，集中在 %d 个时间点%n", peakFixed, spreadFixed);
        System.out.printf("随机 TTL=60~119s：峰值 %d 个 key，分散到 %d 个时间点%n", peakJitter, spreadJitter);
    }

    private static int max(int[] arr) {
        int m = 0;
        for (int v : arr) m = Math.max(m, v);
        return m;
    }

    private static int countNonZero(int[] arr) {
        int c = 0;
        for (int v : arr) if (v > 0) c++;
        return c;
    }
}
