package jhx.design.springboot.experiment.concurrency;

import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 并发与线程安全实验，纯 JDK 实现，不依赖 Spring、Redis 或数据库。
 *
 * 覆盖五个场景：共享计数器、非线程安全集合、双重检查锁、线程池参数与拒绝策略、
 * 共享格式化器。每个场景都跑多轮，统计偏差轮数，而不是只跑一次看现象。
 *
 * 运行方式：
 *   javac -encoding UTF-8 -d out ConcurrencyDemo.java
 *   java -cp out jhx.design.springboot.experiment.concurrency.ConcurrencyDemo all
 *
 * 参数：all / counter / map / list / dcl / pool / date
 */
public class ConcurrencyDemo {

    private static final int ROUNDS = 5;

    public static void main(String[] args) throws Exception {
        String which = args.length > 0 ? args[0] : "all";
        System.out.println("Java " + System.getProperty("java.version")
                + " / " + System.getProperty("os.arch")
                + " / 可用核数 " + Runtime.getRuntime().availableProcessors());
        System.out.println();
        if (which.equals("all") || which.equals("counter")) counter();
        if (which.equals("all") || which.equals("map")) map();
        if (which.equals("all") || which.equals("list")) list();
        if (which.equals("all") || which.equals("dcl")) dcl();
        if (which.equals("all") || which.equals("pool")) pool();
        if (which.equals("all") || which.equals("date")) dateFormat();
    }

    // ---------------------------------------------------------------- 计数器

    private static long plainValue;
    private static final AtomicLong ATOMIC = new AtomicLong();
    private static final LongAdder ADDER = new LongAdder();

    private static void counter() throws Exception {
        int threads = 8;
        int per = 1_000_000;
        long expect = (long) threads * per;

        long t0 = System.nanoTime();
        runParallel(threads, () -> {
            for (int i = 0; i < per; i++) plainValue++;
        });
        long plainCost = (System.nanoTime() - t0) / 1_000_000;

        t0 = System.nanoTime();
        runParallel(threads, () -> {
            for (int i = 0; i < per; i++) ATOMIC.incrementAndGet();
        });
        long atomicCost = (System.nanoTime() - t0) / 1_000_000;

        t0 = System.nanoTime();
        runParallel(threads, () -> {
            for (int i = 0; i < per; i++) ADDER.increment();
        });
        long adderCost = (System.nanoTime() - t0) / 1_000_000;

        System.out.println("[counter] " + threads + " 线程 x " + per + " 次，期望 " + expect);
        System.out.printf("[counter] 普通 long++    实测 %-9d 丢失 %-9d 耗时 %dms%n",
                plainValue, expect - plainValue, plainCost);
        System.out.printf("[counter] AtomicLong     实测 %-9d 丢失 %-9d 耗时 %dms%n",
                ATOMIC.get(), expect - ATOMIC.get(), atomicCost);
        System.out.printf("[counter] LongAdder      实测 %-9d 丢失 %-9d 耗时 %dms%n",
                ADDER.sum(), expect - ADDER.sum(), adderCost);
        System.out.println();
    }

    // ------------------------------------------------------------ 非线程安全集合

    private static void map() throws Exception {
        int threads = 4;
        int per = 4000;
        int expect = threads * per;

        System.out.println("[map] " + threads + " 线程各 put " + per + " 个不重复 key，共 " + ROUNDS + " 轮");

        int badRounds = 0;
        int worstLoss = 0;
        int errors = 0;
        int timeouts = 0;
        for (int r = 0; r < ROUNDS; r++) {
            Map<Integer, Integer> m = new HashMap<>(16);
            int[] err = {0};
            boolean done = runRoundSafely(threads, t -> {
                try {
                    for (int i = 0; i < per; i++) {
                        m.put(t * per + i, i);
                    }
                } catch (RuntimeException e) {
                    err[0]++;
                }
            });
            if (!done) {
                timeouts++;
                continue;
            }
            errors += err[0];
            int loss = expect - m.size();
            if (loss != 0) {
                badRounds++;
                worstLoss = Math.max(worstLoss, loss);
            }
        }
        System.out.printf("[map] HashMap            偏差轮数 %d/%d  最差缺失 %d 条  异常 %d 次  超时 %d 次%n",
                badRounds, ROUNDS, worstLoss, errors, timeouts);

        badRounds = 0;
        worstLoss = 0;
        for (int r = 0; r < ROUNDS; r++) {
            Map<Integer, Integer> m = new ConcurrentHashMap<>(16);
            runParallelIndexed(threads, t -> {
                for (int i = 0; i < per; i++) m.put(t * per + i, i);
            });
            int loss = expect - m.size();
            if (loss != 0) {
                badRounds++;
                worstLoss = Math.max(worstLoss, loss);
            }
        }
        System.out.printf("[map] ConcurrentHashMap  偏差轮数 %d/%d  最差缺失 %d 条%n", badRounds, ROUNDS, worstLoss);
        System.out.println();
    }

    private static void list() throws Exception {
        int threads = 4;
        int per = 2000;
        int expect = threads * per;

        System.out.println("[list] " + threads + " 线程各 add " + per + " 个元素，共 " + ROUNDS + " 轮");

        int badRounds = 0;
        int worstLoss = 0;
        int errors = 0;
        String firstError = "无";
        Set<String> seen = new java.util.TreeSet<>();
        long cost = 0;
        for (int r = 0; r < ROUNDS; r++) {
            List<Integer> l = new ArrayList<>(16);
            long t0 = System.nanoTime();
            try {
                runParallel(threads, () -> {
                    for (int i = 0; i < per; i++) l.add(i);
                });
            } catch (Exception e) {
                errors++;
                Throwable c = e.getCause() != null ? e.getCause() : e;
                seen.add(c.getClass().getSimpleName());
            }
            cost += (System.nanoTime() - t0) / 1_000_000;
            int loss = expect - l.size();
            if (loss != 0) {
                badRounds++;
                worstLoss = Math.max(worstLoss, loss);
            }
        }
        if (!seen.isEmpty()) firstError = String.join("/", seen);
        System.out.printf("[list] ArrayList           偏差轮数 %d/%d  最差缺失 %d 条  抛异常 %d 次（%s）  平均耗时 %dms%n",
                badRounds, ROUNDS, worstLoss, errors, firstError, cost / ROUNDS);

        badRounds = 0;
        worstLoss = 0;
        cost = 0;
        for (int r = 0; r < ROUNDS; r++) {
            List<Integer> l = new CopyOnWriteArrayList<>();
            long t0 = System.nanoTime();
            runParallel(threads, () -> {
                for (int i = 0; i < per; i++) l.add(i);
            });
            cost += (System.nanoTime() - t0) / 1_000_000;
            int loss = expect - l.size();
            if (loss != 0) {
                badRounds++;
                worstLoss = Math.max(worstLoss, loss);
            }
        }
        System.out.printf("[list] CopyOnWriteArrayList 偏差轮数 %d/%d  最差缺失 %d 条  平均耗时 %dms%n",
                badRounds, ROUNDS, worstLoss, cost / ROUNDS);
        System.out.println();
    }

    // ------------------------------------------------------------ 双重检查锁

    private static class IncompleteInit {
        private static IncompleteInit instance;
        final long a;
        final long b;

        private IncompleteInit() {
            this.a = 7;
            this.b = 13;
        }

        static IncompleteInit get() {
            if (instance == null) {
                synchronized (IncompleteInit.class) {
                    if (instance == null) instance = new IncompleteInit();
                }
            }
            return instance;
        }
    }

    private static class VolatileInit {
        private static volatile VolatileInit instance;
        final long a;
        final long b;

        private VolatileInit() {
            this.a = 7;
            this.b = 13;
        }

        static VolatileInit get() {
            if (instance == null) {
                synchronized (VolatileInit.class) {
                    if (instance == null) instance = new VolatileInit();
                }
            }
            return instance;
        }
    }

    private static void dcl() throws Exception {
        int threads = 8;
        int per = 100_000;

        int badNoVolatile = probeDcl(threads, per, false);
        int badVolatile = probeDcl(threads, per, true);

        System.out.println("[dcl] " + threads + " 线程各取 " + per + " 次单例，共 " + ROUNDS + " 轮");
        System.out.printf("[dcl] 非 volatile 观测到未初始化 %d 次%n", badNoVolatile);
        System.out.printf("[dcl] volatile    观测到未初始化 %d 次%n", badVolatile);
        System.out.println("[dcl] 说明：本机 x86 + HotSpot 下未复现属预期结果，"
                + "该问题存在于 JMM 规范层面（引用写入可先于构造完成可见），"
                + "复现依赖重排序与内存模型，不能用“跑不出”反证写法安全");
        System.out.println();
    }

    private static int probeDcl(int threads, int per, boolean useVolatile) throws Exception {
        int bad = 0;
        for (int r = 0; r < ROUNDS; r++) {
            AtomicInteger hit = new AtomicInteger();
            runParallel(threads, () -> {
                for (int i = 0; i < per; i++) {
                    Object o = useVolatile ? VolatileInit.get() : IncompleteInit.get();
                    long a = useVolatile ? ((VolatileInit) o).a : ((IncompleteInit) o).a;
                    long b = useVolatile ? ((VolatileInit) o).b : ((IncompleteInit) o).b;
                    if (a != 7 || b != 13) hit.incrementAndGet();
                }
            });
            bad += hit.get();
            // 每轮重置单例，迫使下一轮重新竞争初始化
            if (useVolatile) {
                java.lang.reflect.Field f = VolatileInit.class.getDeclaredField("instance");
                f.setAccessible(true);
                f.set(null, null);
            } else {
                java.lang.reflect.Field f = IncompleteInit.class.getDeclaredField("instance");
                f.setAccessible(true);
                f.set(null, null);
            }
        }
        return bad;
    }

    // ---------------------------------------------------------------- 线程池

    private static void pool() throws Exception {
        int core = 2;
        int max = 8;
        int queueCap = 4;

        System.out.println("[pool] 参数：core=" + core + " max=" + max);

        // 1. 无界队列：maximumPoolSize 不生效
        ThreadPoolExecutor unbounded = new ThreadPoolExecutor(
                core, max, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        int tasks = 20;
        for (int i = 0; i < tasks; i++) {
            unbounded.execute(() -> sleep(120));
        }
        Thread.sleep(30);
        System.out.printf("[pool] 无界队列提交 %d 个任务：poolSize=%d（max=%d 未生效）队列积压=%d%n",
                tasks, unbounded.getPoolSize(), max, unbounded.getQueue().size());
        unbounded.shutdown();
        unbounded.awaitTermination(5, TimeUnit.SECONDS);

        // 容量上限 = max + 队列容量，超过部分才进入拒绝策略
        int submit = max + queueCap + 2;
        System.out.println("[pool] 有界队列容量 " + queueCap + "，可容纳 " + (max + queueCap)
                + " 个任务，提交 " + submit + " 个");

        ThreadPoolExecutor abort = newPooExt(core, max, queueCap,
                new ThreadPoolExecutor.AbortPolicy());
        int rejected = 0;
        for (int i = 0; i < submit; i++) {
            try {
                abort.execute(() -> sleep(120));
            } catch (RejectedExecutionException e) {
                rejected++;
            }
        }
        System.out.printf("[pool] AbortPolicy          拒绝 %d 个，抛 RejectedExecutionException%n", rejected);
        abort.shutdown();
        abort.awaitTermination(5, TimeUnit.SECONDS);

        ThreadPoolExecutor caller = newPooExt(core, max, queueCap,
                new ThreadPoolExecutor.CallerRunsPolicy());
        String callerThread = Thread.currentThread().getName();
        AtomicInteger ranOnCaller = new AtomicInteger();
        for (int i = 0; i < submit; i++) {
            caller.execute(() -> {
                if (Thread.currentThread().getName().equals(callerThread)) ranOnCaller.incrementAndGet();
                sleep(50);
            });
        }
        System.out.printf("[pool] CallerRunsPolicy     在调用线程执行 %d 个（线程名 %s）%n",
                ranOnCaller.get(), callerThread);
        caller.shutdown();
        caller.awaitTermination(5, TimeUnit.SECONDS);

        ThreadPoolExecutor discard = newPooExt(core, max, queueCap,
                new ThreadPoolExecutor.DiscardPolicy());
        AtomicInteger finished = new AtomicInteger();
        for (int i = 0; i < submit; i++) {
            discard.execute(() -> {
                finished.incrementAndGet();
                sleep(80);
            });
        }
        discard.shutdown();
        discard.awaitTermination(5, TimeUnit.SECONDS);
        System.out.printf("[pool] DiscardPolicy        静默丢弃，实际执行 %d/%d 个，无异常%n",
                finished.get(), submit);

        ThreadPoolExecutor oldest = newPooExt(core, max, queueCap,
                new ThreadPoolExecutor.DiscardOldestPolicy());
        for (int i = 0; i < submit; i++) {
            oldest.execute(() -> sleep(80));
        }
        System.out.printf("[pool] DiscardOldestPolicy  丢弃队首任务，poolSize=%d%n", oldest.getPoolSize());
        oldest.shutdown();
        oldest.awaitTermination(5, TimeUnit.SECONDS);
        System.out.println();
    }

    private static ThreadPoolExecutor newPooExt(int core, int max, int cap,
                                                java.util.concurrent.RejectedExecutionHandler handler) {
        return new ThreadPoolExecutor(core, max, 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(cap), handler);
    }

    // ------------------------------------------------------------ 共享格式化器

    private static void dateFormat() throws Exception {
        int threads = 8;
        int per = 500;

        SimpleDateFormat shared = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        ThreadLocal<SimpleDateFormat> local = ThreadLocal.withInitial(
                () -> new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

        int[] bad = new int[3];
        int[] err = new int[3];

        for (int r = 0; r < ROUNDS; r++) {
            runParallel(threads, () -> {
                for (int i = 0; i < per; i++) {
                    LocalDateTime t = LocalDateTime.of(2026, 1, 1, 0, 0, 0).plusSeconds(i);
                    String want = t.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME).replace('T', ' ');
                    try {
                        if (!want.equals(shared.format(toDate(t)))) bad[0]++;
                    } catch (RuntimeException e) {
                        err[0]++;
                    }
                    try {
                        if (!want.equals(local.get().format(toDate(t)))) bad[1]++;
                    } catch (RuntimeException e) {
                        err[1]++;
                    }
                    if (!want.equals(t.format(fmt))) bad[2]++;
                }
            });
        }
        System.out.println("[date] " + threads + " 线程 x " + per + " 次格式化，共 " + ROUNDS + " 轮，总计 "
                + (threads * per * ROUNDS) + " 次");
        System.out.printf("[date] 共享 SimpleDateFormat    结果错误 %-5d 次  抛异常 %d 次%n", bad[0], err[0]);
        System.out.printf("[date] ThreadLocal SimpleDate   结果错误 %-5d 次  抛异常 %d 次%n", bad[1], err[1]);
        System.out.printf("[date] DateTimeFormatter        结果错误 %-5d 次  抛异常 %d 次%n", bad[2], err[2]);
        System.out.println();
    }

    private static java.util.Date toDate(LocalDateTime t) {
        return java.util.Date.from(t.atZone(java.time.ZoneId.systemDefault()).toInstant());
    }

    // ---------------------------------------------------------------- 工具

    private interface Task {
        void run() throws Exception;
    }

    private interface IndexedTask {
        void run(int index) throws Exception;
    }

    private static void runParallelIndexed(int threads, IndexedTask task) throws Exception {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> list = new ArrayList<>(threads);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            Thread t = new Thread(() -> {
                ready.countDown();
                try {
                    go.await();
                    task.run(idx);
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
            t.start();
            list.add(t);
        }
        ready.await();
        go.countDown();
        for (Thread t : list) t.join();
        if (!errors.isEmpty()) throw new RuntimeException(errors.get(0));
    }

    private static void runParallel(int threads, Task task) throws Exception {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> list = new ArrayList<>(threads);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < threads; i++) {
            Thread t = new Thread(() -> {
                ready.countDown();
                try {
                    go.await();
                    task.run();
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
            t.start();
            list.add(t);
        }
        ready.await();
        go.countDown();
        for (Thread t : list) t.join();
        if (!errors.isEmpty()) throw new RuntimeException(errors.get(0));
    }

    /**
     * 单轮执行带超时保护。JDK 7 及更早的 HashMap 在并发扩容时可能成环挂死，
     * JDK 8 改尾插后不再挂死，但仍会丢数据。超时按“挂死”单独计数。
     */
    private static boolean runRoundSafely(int threads, IndexedTask task) {
        // 守护线程池：某轮若卡死，不阻塞整个进程退出
        ExecutorService pool = Executors.newFixedThreadPool(threads + 1, r -> {
            Thread t = new Thread(r, "cc-round");
            t.setDaemon(true);
            return t;
        });
        try {
            pool.submit(() -> {
                runParallelIndexed(threads, task);
                return null;
            }).get(5, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        } catch (Exception e) {
            return true;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
