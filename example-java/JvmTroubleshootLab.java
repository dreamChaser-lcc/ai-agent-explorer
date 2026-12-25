import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A2 · JVM 深度调优与 Arthas 线上故障实战靶场（零外部依赖，裸 javac/java 运行）
 *
 * 编译：
 *   javac -encoding utf-8 JvmTroubleshootLab.java
 *
 * 运行场景（按参数切换）：
 *   1. 类加载器层级观察：
 *      java JvmTroubleshootLab classloader
 *   2. 故障 1 — CPU 飙升 100%（配合 jstack / Arthas thread -n 3）：
 *      java JvmTroubleshootLab cpu100
 *   3. 故障 2 — 线程死锁（配合 jstack / Arthas thread -b）：
 *      java JvmTroubleshootLab deadlock
 *   4. 故障 3A — 堆内存泄漏自动 OOM + HeapDump：
 *      java -Xms64m -Xmx64m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=heap-oom.hprof JvmTroubleshootLab oom
 *   5. 故障 3B — 缓慢内存泄漏（留足观测窗口，配合 jstat -gcutil / jmap -histo / Arthas dashboard）：
 *      java -Xms64m -Xmx64m JvmTroubleshootLab leak
 *   6. 故障 4 — 线上慢方法无日志（配合 Arthas trace / watch）：
 *      java JvmTroubleshootLab slow
 *   7. GC 演进对比（分别用 -XX:+UseG1GC 与 -XX:+UseZGC -XX:+ZGenerational 跑并配合 -Xlog:gc*）：
 *      java -Xms128m -Xmx128m -XX:+UseG1GC -Xlog:gc:stdout:time,uptime,level,tags JvmTroubleshootLab gc-bench
 */
public class JvmTroubleshootLab {

    /** 防止 JIT 将纯计算死循环优化消除 */
    private static volatile double blackhole = 0.0;

    /** 故障 2：两把互斥锁，故意以相反顺序获取制造死锁 */
    private static final Object LOCK_ORDER = new Object();
    private static final Object LOCK_INVENTORY = new Object();

    /** 故障 3：模拟静态缓存只增不减导致的堆内存泄漏（GC Roots -> 静态字段 -> List -> Payload） */
    private static final List<LeakySessionPayload> LEAK_SESSION_CACHE = new ArrayList<>();

    static class LeakySessionPayload {
        private final int seq;
        private final String sessionKey;
        private final byte[] payload;

        LeakySessionPayload(int seq, int sizeBytes) {
            this.seq = seq;
            this.sessionKey = "session-cache-" + seq;
            this.payload = new byte[sizeBytes];
        }

        public int getSeq() {
            return seq;
        }

        public String getSessionKey() {
            return sessionKey;
        }

        public int getSize() {
            return payload.length;
        }
    }

    public static void main(String[] args) throws Exception {
        long pid = ProcessHandle.current().pid();
        String mode = args.length > 0 ? args[0].toLowerCase() : "help";
        System.out.printf("================================================%n");
        System.out.printf("[JvmTroubleshootLab] PID = %d | Mode = %s | Java = %s%n",
                pid, mode, System.getProperty("java.version"));
        System.out.printf("JVM 参数: %s%n", ManagementFactory.getRuntimeMXBean().getInputArguments());
        System.out.printf("最大堆(-Xmx): %d MB%n", Runtime.getRuntime().maxMemory() / (1024 * 1024));
        System.out.printf("================================================%n");

        switch (mode) {
            case "classloader" -> runClassLoaderDemo();
            case "cpu100" -> runCpu100Demo();
            case "deadlock" -> runDeadlockDemo();
            case "oom" -> runOomDemo(1024 * 1024, 60);
            case "leak" -> runOomDemo(512 * 1024, 450);
            case "slow" -> runSlowMethodDemo();
            case "gc-bench" -> runGcBenchDemo();
            default -> printHelp();
        }
    }

    private static void printHelp() {
        System.out.println("请传入场景参数: classloader | cpu100 | deadlock | oom | leak | slow | gc-bench");
    }

    /**
     * 场景 0：打印类加载器双亲委派链 + 线程上下文类加载器（TCCL）
     */
    private static void runClassLoaderDemo() {
        System.out.println("1. String.class ClassLoader         = " + String.class.getClassLoader()
                + "  (null 表示 Bootstrap ClassLoader，由 C++ 实现)");
        System.out.println("2. DriverManager.class ClassLoader  = " + java.sql.DriverManager.class.getClassLoader()
                + "  (PlatformClassLoader，JDK 9+ 替代 ExtClassLoader)");
        ClassLoader appLoader = JvmTroubleshootLab.class.getClassLoader();
        System.out.println("3. JvmTroubleshootLab ClassLoader   = " + appLoader);
        System.out.println("4. App -> Parent                    = " + appLoader.getParent());
        System.out.println("5. App -> Parent -> Parent          = " + appLoader.getParent().getParent());
        System.out.println("6. 当前线程 TCCL (SPI 破局关键)     = " + Thread.currentThread().getContextClassLoader());
    }

    /**
     * 故障 1：制造单个高 CPU 线程（order-calc-worker）与一个正常休眠对照组线程（heartbeat-worker）
     */
    private static void runCpu100Demo() throws InterruptedException {
        Thread normalWorker = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "heartbeat-worker");
        normalWorker.setDaemon(true);
        normalWorker.start();

        Thread cpuBurner = new Thread(JvmTroubleshootLab::hotLoopCompute, "order-calc-worker");
        cpuBurner.start();

        System.out.println("[cpu100] 已启动高负载线程 order-calc-worker（按 Ctrl+C 结束，或等待排查后终止）...");
        cpuBurner.join();
    }

    /**
     * 故障点：无休眠的密集哈希计算死循环（用于 jstack / Arthas thread -n 3 精准抓行号）
     */
    private static void hotLoopCompute() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long counter = 0;
            while (!Thread.currentThread().isInterrupted()) {
                byte[] digest = md.digest(("order-price-recalc-" + counter++).getBytes(StandardCharsets.UTF_8));
                blackhole += (digest[0] & 0xFF) * 0.0001;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 故障 2：双线程交叉持有并等待对方锁，100% 触发 JVM 级死锁
     */
    private static void runDeadlockDemo() throws InterruptedException {
        Thread t1 = new Thread(() -> {
            synchronized (LOCK_ORDER) {
                System.out.println("[deadlock] payment-lock-thread 已拿到 LOCK_ORDER，准备申请 LOCK_INVENTORY...");
                sleepQuietly(300);
                synchronized (LOCK_INVENTORY) {
                    System.out.println("[deadlock] payment-lock-thread 拿到双锁（永远不会执行到这里）");
                }
            }
        }, "payment-lock-thread");

        Thread t2 = new Thread(() -> {
            synchronized (LOCK_INVENTORY) {
                System.out.println("[deadlock] inventory-lock-thread 已拿到 LOCK_INVENTORY，准备申请 LOCK_ORDER...");
                sleepQuietly(300);
                synchronized (LOCK_ORDER) {
                    System.out.println("[deadlock] inventory-lock-thread 拿到双锁（永远不会执行到这里）");
                }
            }
        }, "inventory-lock-thread");

        t1.start();
        t2.start();
        System.out.println("[deadlock] 死锁已构造，请使用 jstack <pid> 或 Arthas thread -b 抓现行！");
        t1.join();
        t2.join();
    }

    /**
     * 故障 3：模拟静态集合内存泄漏直至触发 OutOfMemoryError: Java heap space
     */
    private static void runOomDemo(int chunkBytes, long intervalMs) {
        System.out.printf("[oom/leak] 每 %d ms 往静态集合 LEAK_SESSION_CACHE 塞入 %d KB，不释放...%n",
                intervalMs, chunkBytes / 1024);
        int seq = 0;
        try {
            while (true) {
                seq++;
                LEAK_SESSION_CACHE.add(new LeakySessionPayload(seq, chunkBytes));
                if (seq % 8 == 0) {
                    long usedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
                    System.out.printf("[oom/leak] 已缓存对象=%d 个, 估算已用堆=%d MB%n",
                            LEAK_SESSION_CACHE.size(), usedMb);
                }
                sleepQuietly(intervalMs);
            }
        } catch (OutOfMemoryError oom) {
            System.err.printf("[oom/leak] 触发 OOM！累计塞入对象=%d 个, 错误=%s%n",
                    LEAK_SESSION_CACHE.size(), oom);
            throw oom;
        }
    }

    /**
     * 故障 4：模拟线上持续流量中的隐蔽慢方法（没有任何耗时日志，需靠 Arthas trace / watch 定位）
     */
    private static void runSlowMethodDemo() {
        OrderQueryService service = new OrderQueryService();
        System.out.println("[slow] 已启动模拟业务流量（每 1.2 秒调用一次 OrderQueryService.handleOrderRequest），适合用 Arthas trace / watch 排查...");
        long orderId = 1000;
        while (!Thread.currentThread().isInterrupted()) {
            orderId++;
            try {
                String result = service.handleOrderRequest(orderId, "user-" + (orderId % 3 + 1));
                if (orderId % 5 == 1) {
                    System.out.println("[slow] 心跳抽样: " + result);
                }
            } catch (IllegalStateException ex) {
                // 模拟业务兜底吞掉/简短记录异常，方便 Arthas watch -e 抓异常入参
                System.out.println("[slow] 订单 " + orderId + " 触发降级分支: " + ex.getMessage());
            }
            sleepQuietly(1200);
        }
    }

    /**
     * 模拟 Spring 风格三层调用链中的慢方法热点
     */
    static class OrderQueryService {

        public String handleOrderRequest(long orderId, String userId) {
            validatePermission(userId);
            String dbRow = queryDatabaseLegacy(orderId);
            String profile = enrichUserProfile(userId);
            return dbRow + " | " + profile;
        }

        private void validatePermission(String userId) {
            sleepQuietly(8);
        }

        /** 真正的慢点：模拟未走索引的全表扫描或慢 SQL（耗时 220~340ms），且 orderId%5==0 抛异常 */
        private String queryDatabaseLegacy(long orderId) {
            int delayMs = 220 + ThreadLocalRandom.current().nextInt(120);
            sleepQuietly(delayMs);
            if (orderId % 5 == 0) {
                throw new IllegalStateException("LEGACY_SQL_TIMEOUT_FOR_ORDER_" + orderId);
            }
            return "order#" + orderId + "(amount=199.00)";
        }

        private String enrichUserProfile(String userId) {
            sleepQuietly(35);
            return "vip=" + userId;
        }
    }

    /**
     * 场景 7：GC 压力基准，用于对比 G1 GC 与 JDK 21 分代 ZGC 的停顿时间与 GC 日志特征
     */
    private static void runGcBenchDemo() {
        List<byte[]> oldGenSurvivors = new ArrayList<>();
        long startNs = System.nanoTime();
        System.out.println("[gc-bench] 开始分配短命对象 + 少量晋升老年代对象（约 4~6 秒完成）...");
        for (int round = 0; round < 350; round++) {
            // 制造大量朝生夕死的年轻代对象
            for (int i = 0; i < 60; i++) {
                byte[] ephemeral = new byte[32 * 1024]; // 32KB
                blackhole += ephemeral.length;
            }
            // 每 10 轮保留一个 256KB 对象进入老年代，达到 40MB 时清空模拟周期性缓存淘汰
            if (round % 10 == 0) {
                oldGenSurvivors.add(new byte[256 * 1024]);
                if (oldGenSurvivors.size() > 140) {
                    oldGenSurvivors.clear();
                }
            }
            sleepQuietly(10);
        }
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000;
        System.out.printf("[gc-bench] 压测完成，总耗时=%d ms, 当前存活老年代缓存块=%d%n",
                elapsedMs, oldGenSurvivors.size());
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
