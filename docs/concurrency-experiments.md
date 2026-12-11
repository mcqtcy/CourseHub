# 并发与线程安全实验

代码：`src/main/java/jhx/design/springboot/experiment/concurrency/ConcurrencyDemo.java`
纯 JDK 实现，不依赖 Spring、Redis 或数据库。除计数器外每个场景跑 5 轮并统计偏差轮数，不靠单次运行看现象。

## 一、环境

| 项 | 值 |
|---|---|
| JDK | 21.0.8 (HotSpot) |
| CPU 架构 | amd64，可用核数 16 |
| 运行日期 | 2026-12-11 |
| 运行方式 | `javac -encoding UTF-8 -d out/cc src/main/java/jhx/design/springboot/experiment/concurrency/ConcurrencyDemo.java`，再 `java -cp out/cc jhx.design.springboot.experiment.concurrency.ConcurrencyDemo all` |
| 参数 | `all` / `counter` / `map` / `list` / `dcl` / `pool` / `date` |

## 二、结果总表

| 场景 | 对照组 | 无防护实测 | 线程安全实现 | 结论 |
|---|---|---|---|---|
| 共享计数器 | 8 线程 × 100 万次 | 实测 2,610,715 / 8,000,000，丢失 5,389,285 次（67.4%） | AtomicLong 800 万全中，89ms；LongAdder 800 万全中，26ms | `++` 不是原子操作，丢失量与线程数正相关 |
| 并发写入 HashMap | 4 线程 × 4000 个不重复 key，5 轮 | 5/5 轮丢数据，最差缺失 3,207 / 16,000 条（20.0%） | ConcurrentHashMap 0/5 轮偏差，size 精确 | 并发 put 会丢条目，且 `size()` 不可信 |
| 并发 add ArrayList | 4 线程 × 2000 个元素，5 轮 | 5/5 轮丢元素，最差缺失 4,719 / 8,000（59.0%），另有单轮抛 ArrayIndexOutOfBoundsException | CopyOnWriteArrayList 0/5 轮偏差，耗时 25ms 对 0–2ms | 丢数据不报错，偶发越界异常才是唯一显式信号 |
| 双重检查锁单例 | 8 线程 × 10 万次取实例，5 轮 | 非 volatile 版：0 次观测到未初始化 | volatile 版：0 次 | 本机未复现，见第四节说明 |
| 线程池参数 | core=2, max=8 | 无界队列：poolSize 恒为 2，队列积压 18，max 完全不生效 | 有界队列容量 4 时容量上限为 12 | 队列类型决定 maxPoolSize 是否起作用 |
| 共享格式化器 | 8 线程 × 500 次 × 5 轮 = 20,000 次 | SimpleDateFormat 共享：结果错误 10,627 次（53.1%），不抛异常 | ThreadLocal 版 0 错；DateTimeFormatter 0 错 | 错误以“结果不对”出现，不是以异常出现 |

## 三、逐项细节

### 1. 共享计数器

三组各跑 8 线程 × 100 万次，期望值 8,000,000。

| 写法 | 实测值 | 丢失 | 耗时 |
|---|---|---|---|
| `long++` | 2,610,715 | 5,389,285 | 42ms |
| `AtomicLong.incrementAndGet()` | 8,000,000 | 0 | 89ms |
| `LongAdder.increment()` | 8,000,000 | 0 | 26ms |

重复运行三次，普通 `++` 的实测值分别在 125 万–288 万之间，丢失比例 64%–84%。`++` 编译为取值、加一、写回三步，三步之间可被其他线程插入。LongAdder 通过分段累加把竞争分散到多个 Cell，因此在高并发累加场景比 AtomicLong 更快；取值需要 `sum()` 汇总，不保证时刻精确。

### 2. 并发写入 HashMap

4 线程各 put 4000 个互不重复的 key，共 5 轮，用守护线程池加 5 秒超时保护；超时的轮次单独计数，因为 JDK 8 的 HashMap 在并发扩容时可能长时间不返回。

- 本次快照：5/5 轮 size 小于期望值，最差缺失 3,207 条。
- 连续三次运行共 15 轮：14 轮丢数据，最差缺失 4,412 条（27.6%）；1 轮超过 5 秒未返回。
- 异常次数 0：整个过程没有任何报错。
- ConcurrentHashMap 同样条件下 5/5 轮 size 精确等于 16,000。

### 3. 并发 add ArrayList

4 线程各 add 2000 个元素，期望 8000 个，共 5 轮。

- 5/5 轮元素数低于期望值，最差缺失 4,719 条。
- 其中一次运行抛过 1 次 `ArrayIndexOutOfBoundsException`：扩容瞬间两个线程同时写同一个下标，`elementData[s]` 越界。
- 同样的写入量，CopyOnWriteArrayList 数量精确，耗时 25ms；ArrayList 单轮 0–2ms。写多读少的场景不适合 CopyOnWrite。

### 4. 双重检查锁

两版实现结构相同，唯一差别是单例字段是否加 `volatile`，各跑 8 线程 × 10 万次、5 轮，共 400 万次读取，每次校验构造中写入的两个 long 字段是否都为预期值。

- 非 volatile 版：0 次观测到未初始化。
- volatile 版：0 次。

未复现属预期结果。`instance = new Singleton()` 在字节码层面分为分配、构造、赋值三步，非 volatile 下赋值可能先于构造完成对其他线程可见，这是 JMM 规范允许的重排序；x86 的强内存模型和 HotSpot 的即时编译使该重排序在本机极少出现。结论是：能跑通不等于写法安全，这类问题只能按规范写，不能靠压测证伪。正确写法是 `private static volatile`，或直接用静态内部类 / 枚举单例。

### 5. 线程池参数与拒绝策略

参数 core=2、max=8。

**无界队列**：`LinkedBlockingQueue` 不指定容量时，提交 20 个任务后 `poolSize` 恒为 2，队列积压 18 个，maximumPoolSize 形同虚设。线程池扩容的前提是队列已满，队列不满就只用到核心线程。

**有界队列**：容量 4，容量上限为 max + 队列容量 = 12，提交 14 个任务，超出 2 个进入拒绝策略。

| 拒绝策略 | 表现 |
|---|---|
| AbortPolicy | 拒绝 2 个，抛 RejectedExecutionException，由调用方感知 |
| CallerRunsPolicy | 由提交任务的 main 线程执行，形成自然的反压 |
| DiscardPolicy | 静默丢弃，实际执行 12/14，无任何异常 |
| DiscardOldestPolicy | 丢弃队首任务，poolSize 达到 8 |

DiscardPolicy 的静默丢弃最危险：调用方无法从返回值或异常判断任务是否执行。

### 6. 共享 SimpleDateFormat

`SimpleDateFormat` 内部持有 `Calendar` 作为可变状态，并发调用会互相覆盖。共享一个实例跑 20,000 次格式化，结果错误 10,627 次，占 53.1%，但异常次数为 0——错误以“格式化出来的时间不对”的形式出现，不做结果比对根本发现不了。ThreadLocal 实例和 `DateTimeFormatter`（不可变，JDK 8 起）均为 0 错。

## 四、口径与局限

1. 单机、单次运行，数字随机器负载波动；丢失比例给的是本次快照与重复运行的区间，不宣称是理论值。
2. HashMap 实验的超时轮次按“5 秒未返回”计，不宣称一定是死循环；JDK 7 的并发扩容会成环导致永久挂死，JDK 8 改为尾插后不再成环，但仍可能长时间不返回并丢数据。
3. 双重检查锁一项是负结果：本机未复现，报告里如实保留，不把“跑不出来”当作“没问题”。
4. 所有实验只用 JDK 类，未引入 jcstress、JMH 等并发测试工具；测量方式是墙钟时间与结果比对，不是微基准，耗时不用于横向比较多线程库的绝对性能。

## 五、与项目的关系

选课系统在高并发下有三个真实的并发点：热门课程余量扣减、批量导入成绩、课程热度榜缓存。前两者对应共享计数与共享集合，第三者对应 Redis 实验。这份实验的作用是把“线程安全”从概念落到可复现的数字上，出现线上问题时能说出该查哪里：先看写入量对不对，再看有没有报错，最后看是否在扩容边界上。
