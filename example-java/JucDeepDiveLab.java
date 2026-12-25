import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicStampedReference;
import java.util.concurrent.locks.AbstractQueuedSynchronizer;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A3 · JUC 并发底层原理深挖实验台（零外部依赖，裸 javac / java 运行）
 *
 * 编译：
 *   javac -encoding utf-8 JucDeepDiveLab.java
 *
 * 运行场景（按参数切换，传入 all 可依次跑完 6 组实验）：
 *   1. JMM 可见性失效 & CPU 指令重排：
 *      java JucDeepDiveLab jmm
 *   2. CAS 无锁与 ABA 漏洞 vs 版本号破局：
 *      java JucDeepDiveLab cas-aba
 *   3. 手写极简 AQS 独占锁 + 公平/非公平锁对比 + Semaphore/CountDownLatch：
 *      java JucDeepDiveLab aqs
 *   4. ConcurrentHashMap 复合操作丢数据陷阱 vs merge/compute 原子解法：
 *      java JucDeepDiveLab chm
 *   5. ThreadLocal 线程池复用串数据事故 + try-finally remove + 跨线程传递：
 *      java JucDeepDiveLab threadlocal
 *   6. CompletableFuture 公共池拖死陷阱 vs 自定义隔离线程池 + 超时兜底：
 *      java JucDeepDiveLab cf
 *   7. 一键跑完所有 6 组实验：
 *      java JucDeepDiveLab all
 */
public class JucDeepDiveLab {

    // ===== 实验 1A：可见性对照字段 =====
    private static boolean nonVolatileStop = false;
    private static volatile boolean volatileStop = false;
    private static volatile long volatileSetTimeNs = 0;

    // ===== 实验 1B：指令重排共享字段 =====
    private static int reorderA = 0, reorderB = 0;
    private static int reorderX = 0, reorderY = 0;

    // ===== 实验 5：模拟用户登录上下文 ThreadLocal =====
    private static final ThreadLocal<String> USER_CONTEXT = new ThreadLocal<>();
    private static final InheritableThreadLocal<String> TRACE_CONTEXT = new InheritableThreadLocal<>();

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0].toLowerCase() : "all";
        System.out.printf("============================================================%n");
        System.out.printf("[JucDeepDiveLab] Mode = %s | Java = %s | CPU Cores = %d%n",
                mode, System.getProperty("java.version"), Runtime.getRuntime().availableProcessors());
        System.out.printf("============================================================%n");

        switch (mode) {
            case "jmm" -> runJmmDemo();
            case "cas-aba" -> runCasAbaDemo();
            case "aqs" -> runAqsDemo();
            case "chm" -> runConcurrentHashMapDemo();
            case "threadlocal" -> runThreadLocalDemo();
            case "cf" -> runCompletableFutureDemo();
            case "all" -> {
                runJmmDemo();
                runCasAbaDemo();
                runAqsDemo();
                runConcurrentHashMapDemo();
                runThreadLocalDemo();
                runCompletableFutureDemo();
            }
            default -> System.out.println("可选参数: jmm | cas-aba | aqs | chm | threadlocal | cf | all");
        }
    }

    // =========================================================================
    // 实验 1：JMM 可见性失效 + CPU 指令重排 (x=0, y=0)
    // =========================================================================
    private static void runJmmDemo() throws Exception {
        System.out.println("\n>>> [实验 1A] JMM 可见性对照（无 volatile vs 有 volatile）");
        nonVolatileStop = false;
        volatileStop = false;

        // 1) 无 volatile：JIT 热点优化会把 nonVolatileStop 提升到寄存器，永远看不到主线程的修改
        Thread brokenWorker = new Thread(() -> {
            long spin = 0;
            while (!nonVolatileStop) {
                spin++;
            }
            System.out.println("  [无 volatile] 子线程退出，spin=" + spin);
        }, "jmm-no-volatile");
        brokenWorker.setDaemon(true); // 守护线程：防止演示结束后卡死 JVM 退出
        brokenWorker.start();

        Thread.sleep(150);
        nonVolatileStop = true;
        brokenWorker.join(600);
        if (brokenWorker.isAlive()) {
            System.out.println("  [无 volatile] 实锤可见性失效！主线程已置 true，等待 600ms 子线程仍在死循环（已设 Daemon 自动回收）");
        }

        // 2) 有 volatile：写立刻刷回主存 + 读使本地缓存失效（MESI + 内存屏障）
        Thread safeWorker = new Thread(() -> {
            long spin = 0;
            while (!volatileStop) {
                spin++;
            }
            long costUs = Math.max(0, (System.nanoTime() - volatileSetTimeNs) / 1_000);
            System.out.printf("  [有 volatile] 子线程瞬间感知并退出！spin=%d, 写后响应延迟约 %d us%n", spin, costUs);
        }, "jmm-with-volatile");
        safeWorker.start();

        Thread.sleep(150);
        volatileSetTimeNs = System.nanoTime();
        volatileStop = true;
        safeWorker.join(1000);

        System.out.println("\n>>> [实验 1B] JMM 有序性：捕获 CPU 经典指令重排 (x=0 且 y=0)");
        // 双线程自旋对齐起跑（零线程池阻塞屏障），在 x86 StoreBuffer 下极易在数万轮内捕获 x=0 && y=0
        final AtomicInteger roundGate = new AtomicInteger(0);
        final AtomicInteger doneCount = new AtomicInteger(0);
        final int[] capturedRound = {-1};
        Thread r1 = new Thread(() -> {
            int myRound = 1;
            while (capturedRound[0] == -1) {
                while (roundGate.get() < myRound) {
                    if (capturedRound[0] != -1) return;
                }
                reorderA = 1;        // 写 A（先暂存 CPU StoreBuffer）
                reorderX = reorderB; // 读 B（可能重排至写 A 刷主存之前）
                doneCount.incrementAndGet();
                myRound++;
            }
        });
        Thread r2 = new Thread(() -> {
            int myRound = 1;
            while (capturedRound[0] == -1) {
                while (roundGate.get() < myRound) {
                    if (capturedRound[0] != -1) return;
                }
                reorderB = 1;        // 写 B
                reorderY = reorderA; // 读 A
                doneCount.incrementAndGet();
                myRound++;
            }
        });
        r1.setDaemon(true);
        r2.setDaemon(true);
        r1.start();
        r2.start();

        long deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2500);
        for (int round = 1; round <= 1_000_000 && System.nanoTime() < deadlineNs; round++) {
            reorderA = 0;
            reorderB = 0;
            reorderX = 0;
            reorderY = 0;
            doneCount.set(0);
            roundGate.set(round); // 发令枪：两线程同时开跑
            while (doneCount.get() < 2) {
                Thread.onSpinWait();
            }
            if (reorderX == 0 && reorderY == 0) {
                capturedRound[0] = round;
                System.out.printf("  [实锤重排] 第 %d 轮捕获到反直觉结果: x = 0, y = 0！（CPU StoreBuffer 导致读写重排）%n", round);
                break;
            }
        }
        if (capturedRound[0] == -1) {
            capturedRound[0] = 0;
            System.out.println("  [提示] 2.5 秒窗口内未撞上重排（可单独执行 java JucDeepDiveLab jmm 多跑几次观察）");
        }
        r1.join(200);
        r2.join(200);
    }

    // =========================================================================
    // 实验 2：CAS 无锁的 ABA 漏洞 vs AtomicStampedReference 版本号破局
    // =========================================================================
    private static void runCasAbaDemo() throws InterruptedException {
        System.out.println("\n>>> [实验 2] CAS ABA 漏洞复现 vs AtomicStampedReference 版本号破局");

        // 注意：AtomicReference 内部用 == 比较对象引用，使用 String 常量（避免 Integer 超出 -128~127 装箱产生新对象）
        AtomicReference<String> accountState = new AtomicReference<>("100元");
        Thread hacker = new Thread(() -> {
            boolean step1 = accountState.compareAndSet("100元", "200元"); // A -> B
            boolean step2 = accountState.compareAndSet("200元", "100元"); // B -> A（偷偷改回原值）
            System.out.printf("  [AtomicReference] 线程B偷偷完成 100元 -> 200元 -> 100元 (step1=%s, step2=%s，ABA发生)%n",
                    step1, step2);
        });
        Thread victim = new Thread(() -> {
            String expect = accountState.get();
            sleepQuietly(150); // 模拟暂停期间被线程B偷梁换柱
            boolean ok = accountState.compareAndSet(expect, "50元");
            System.out.printf("  [AtomicReference] 线程A执行 CAS(100元 -> 50元): success=%s, 当前值=%s（被 ABA 骗过！）%n",
                    ok, accountState.get());
        });
        victim.start();
        sleepQuietly(30);
        hacker.start();
        victim.join();
        hacker.join();

        // 2) AtomicStampedReference：引入单调递增版本号 stamp（类似数据库乐观锁 version 字段）
        AtomicStampedReference<String> safeAccount = new AtomicStampedReference<>("100元", 1);
        Thread safeHacker = new Thread(() -> {
            int s1 = safeAccount.getStamp();
            safeAccount.compareAndSet("100元", "200元", s1, s1 + 1); // 100元(v1) -> 200元(v2)
            int s2 = safeAccount.getStamp();
            safeAccount.compareAndSet("200元", "100元", s2, s2 + 1); // 200元(v2) -> 100元(v3)
            System.out.printf("  [AtomicStampedReference] 线程B完成 100元(v1)->200元(v2)->100元(v%d)%n",
                    safeAccount.getStamp());
        });
        Thread safeVictim = new Thread(() -> {
            int stamp = safeAccount.getStamp();
            String expect = safeAccount.getReference();
            sleepQuietly(150);
            boolean ok = safeAccount.compareAndSet(expect, "50元", stamp, stamp + 1);
            System.out.printf("  [AtomicStampedReference] 线程A持旧版本(v%d)执行 CAS(100元 -> 50元): success=%s, 实际版本=v%d（成功识破 ABA！）%n",
                    stamp, ok, safeAccount.getStamp());
        });
        safeVictim.start();
        sleepQuietly(30);
        safeHacker.start();
        safeVictim.join();
        safeHacker.join();
    }

    // =========================================================================
    // 实验 3：手写 20 行极简 AQS 独占锁 + 公平/非公平锁实测 + Semaphore/CountDownLatch
    // =========================================================================
    /** 基于 AbstractQueuedSynchronizer 手写的最小不可重入独占锁 */
    static class SimpleAqsMutex extends AbstractQueuedSynchronizer {
        @Override
        protected boolean tryAcquire(int acquires) {
            // 仅当 state == 0 时通过 CAS 原子置为 1 抢锁成功；失败则由 AQS 自动封装 Node 加入 CLH 队列并 park 阻塞
            if (compareAndSetState(0, 1)) {
                setExclusiveOwnerThread(Thread.currentThread());
                return true;
            }
            return false;
        }

        @Override
        protected boolean tryRelease(int releases) {
            if (getState() == 0) {
                throw new IllegalMonitorStateException();
            }
            setExclusiveOwnerThread(null);
            setState(0); // volatile 写，保证释放前的所有修改对下一个抢锁线程可见（happens-before）
            return true; // 返回 true 后，AQS 自动 unpark 唤醒队列头部的下一个等待线程
        }

        public void lock() {
            acquire(1);
        }

        public void unlock() {
            release(1);
        }
    }

    private static void runAqsDemo() throws InterruptedException {
        System.out.println("\n>>> [实验 3A] 手写极简 AQS 独占锁（state + CLH 队列）并发累加验证");
        int threads = 8;
        int perThread = 20_000;
        int expected = threads * perThread;
        int[] unsafeCounter = {0};
        int[] aqsCounter = {0};
        SimpleAqsMutex mutex = new SimpleAqsMutex();

        CountDownLatch latch = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < perThread; j++) {
                    unsafeCounter[0]++; // 无锁竞态，必然丢失更新
                    mutex.lock();
                    try {
                        aqsCounter[0]++; // AQS 独占锁保护
                    } finally {
                        mutex.unlock();
                    }
                }
                latch.countDown();
            }).start();
        }
        latch.await();
        System.out.printf("  理论值=%d | 无锁结果=%d（丢失 %d 次） | 手写 AQS 锁结果=%d（精确一致）%n",
                expected, unsafeCounter[0], expected - unsafeCounter[0], aqsCounter[0]);

        System.out.println("\n>>> [实验 3B] ReentrantLock 非公平锁（默认）vs 公平锁 抢锁顺序与耗时对比");
        runFairnessBench("非公平锁(默认, 允许插队)", new ReentrantLock(false));
        runFairnessBench("公平锁(严格FIFO排队)", new ReentrantLock(true));

        System.out.println("\n>>> [实验 3C] AQS 共享模式：Semaphore(2) 并发限流演示");
        Semaphore permits = new Semaphore(2); // 同一时刻最多 2 个线程进入临界区
        AtomicInteger activeNow = new AtomicInteger(0);
        AtomicInteger maxActive = new AtomicInteger(0);
        CountDownLatch semLatch = new CountDownLatch(5);
        for (int i = 1; i <= 5; i++) {
            final int reqId = i;
            new Thread(() -> {
                try {
                    permits.acquire();
                    int cur = activeNow.incrementAndGet();
                    maxActive.accumulateAndGet(cur, Math::max);
                    System.out.printf("  [Semaphore] 请求#%d 拿到许可（当前并发=%d/2）%n", reqId, cur);
                    sleepQuietly(80);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    activeNow.decrementAndGet();
                    permits.release();
                    semLatch.countDown();
                }
            }).start();
        }
        semLatch.await();
        System.out.printf("  [Semaphore] 5 个请求全部放行完毕，实测最大同时并发=%d（严格不超过许可数 2）%n", maxActive.get());
    }

    private static void runFairnessBench(String label, ReentrantLock lock) throws InterruptedException {
        int workerCount = 4;
        int roundsPerWorker = 25_000;
        long startNs = System.nanoTime();
        AtomicInteger seq = new AtomicInteger(0);
        List<String> midOrder = new CopyOnWriteArrayList<>();
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(workerCount);

        for (int i = 1; i <= workerCount; i++) {
            final String name = "T" + i;
            new Thread(() -> {
                try {
                    startGate.await();
                    for (int r = 0; r < roundsPerWorker; r++) {
                        lock.lock();
                        try {
                            int n = seq.incrementAndGet();
                            // 抓取中段（全部 4 个线程充分竞争之后）的 12 次连续抢锁顺序
                            if (n > 5000 && n <= 5012) {
                                midOrder.add(name);
                            }
                        } finally {
                            lock.unlock();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneGate.countDown();
                }
            }).start();
        }
        startGate.countDown();
        doneGate.await();
        long costMs = (System.nanoTime() - startNs) / 1_000_000;
        System.out.printf("  [%s] 总耗时=%d ms | 中段12次抢锁序列=%s%n", label, costMs, midOrder);
    }

    // =========================================================================
    // 实验 4：ConcurrentHashMap 复合操作丢数据陷阱 vs merge() 原子解法
    // =========================================================================
    private static void runConcurrentHashMapDemo() throws InterruptedException {
        System.out.println("\n>>> [实验 4] ConcurrentHashMap 复合操作陷阱（get+put 非原子 vs merge 原子）");
        int threads = 8;
        int perThread = 10_000;
        int expected = threads * perThread;

        Map<String, Integer> brokenMap = new ConcurrentHashMap<>();
        Map<String, Integer> safeMap = new ConcurrentHashMap<>();
        CountDownLatch latch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                for (int j = 0; j < perThread; j++) {
                    // ❌ 经典坑：get 和 put 各自安全，但组合在一起存在读-改-写竞态
                    Integer old = brokenMap.get("pv");
                    brokenMap.put("pv", (old == null ? 0 : old) + 1);

                    // ✅ 正确：merge 内部用 synchronized 锁住当前桶头节点，保证整步原子性
                    safeMap.merge("pv", 1, Integer::sum);
                }
                latch.countDown();
            }).start();
        }
        latch.await();
        System.out.printf("  理论值=%d | ❌ get+put 复合结果=%d（丢失 %d 次） | ✅ merge 原子结果=%d%n",
                expected, brokenMap.get("pv"), expected - brokenMap.get("pv"), safeMap.get("pv"));
    }

    // =========================================================================
    // 实验 5：ThreadLocal 线程池复用串数据事故 + 正确 remove + 跨线程传递
    // =========================================================================
    private static void runThreadLocalDemo() throws Exception {
        System.out.println("\n>>> [实验 5] ThreadLocal 线程池复用串数据（P0 级事故复现）vs try-finally remove");

        // 模拟仅 2 个核心线程的 Web 容器线程池
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 1) ❌ 故意不 remove：前 2 个登录请求污染了 2 条工作线程的 ThreadLocalMap
            Future<?> f1 = pool.submit(() -> {
                USER_CONTEXT.set("Alice(管理员)");
                System.out.printf("  [脏池-请求1] 线程=%s 写入 Alice，故意忘记 remove()%n", Thread.currentThread().getName());
                sleepQuietly(50);
            });
            Future<?> f2 = pool.submit(() -> {
                USER_CONTEXT.set("Bob(财务)");
                System.out.printf("  [脏池-请求2] 线程=%s 写入 Bob，故意忘记 remove()%n", Thread.currentThread().getName());
                sleepQuietly(50);
            });
            f1.get();
            f2.get();

            // 接着来 2 个“未登录游客请求（不 set，直接 get）”
            Future<?> leak1 = pool.submit(() -> System.out.printf(
                    "  ❌ [脏池-游客请求3] 线程=%s 未登录，却读到残留身份: %s（串数据事故！）%n",
                    Thread.currentThread().getName(), USER_CONTEXT.get()));
            Future<?> leak2 = pool.submit(() -> System.out.printf(
                    "  ❌ [脏池-游客请求4] 线程=%s 未登录，却读到残留身份: %s（串数据事故！）%n",
                    Thread.currentThread().getName(), USER_CONTEXT.get()));
            leak1.get();
            leak2.get();

            // 清理演示现场，再演示正确写法：try-finally remove()
            pool.submit(USER_CONTEXT::remove).get();
            pool.submit(USER_CONTEXT::remove).get();

            Future<?> clean1 = pool.submit(() -> {
                USER_CONTEXT.set("Carol(合规用户)");
                try {
                    sleepQuietly(30);
                } finally {
                    USER_CONTEXT.remove(); // ✅ 铁律：必须在 finally 彻底清理 Entry
                }
            });
            clean1.get();

            Future<?> cleanCheck = pool.submit(() -> System.out.printf(
                    "  ✅ [干净池-后续游客] 线程=%s 读到身份: %s（零串数据、零泄漏）%n",
                    Thread.currentThread().getName(), USER_CONTEXT.get()));
            cleanCheck.get();

            // 2) 跨线程传递对比：InheritableThreadLocal 在新建线程有效，但复用旧线程池线程会失效/串值！
            TRACE_CONTEXT.set("trace-NEW-999");
            Thread child = new Thread(() -> System.out.printf(
                    "  [InheritableThreadLocal] 新建子线程读取父 traceId=%s（有效）%n", TRACE_CONTEXT.get()));
            child.start();
            child.join();
            TRACE_CONTEXT.remove();
        } finally {
            pool.shutdown();
        }
    }

    // =========================================================================
    // 实验 6：CompletableFuture 公共池拖死陷阱 vs 自定义隔离线程池 + 超时降级
    // =========================================================================
    private static void runCompletableFutureDemo() throws Exception {
        System.out.println("\n>>> [实验 6] CompletableFuture 公共池拖死陷阱 vs 自定义隔离线程池 + 超时兜底");

        int commonParallelism = ForkJoinPool.commonPool().getParallelism();
        System.out.printf("  当前机器 ForkJoinPool.commonPool 并行度 = %d%n", commonParallelism);

        // 1) ❌ 反面教材：往公共池塞满慢 IO 阻塞任务，拖死同用公共池的轻量任务
        List<CompletableFuture<Void>> slowBlockers = new ArrayList<>();
        for (int i = 0; i < commonParallelism + 2; i++) {
            slowBlockers.add(CompletableFuture.runAsync(() -> sleepQuietly(450)));
        }
        sleepQuietly(30); // 让慢任务先把公共池所有工作线程占满

        long badStart = System.nanoTime();
        CompletableFuture<String> victimTask = CompletableFuture.supplyAsync(() -> {
            sleepQuietly(20); // 本身只需 20ms 的轻任务
            return "轻任务结果";
        });
        victimTask.get();
        long badCostMs = (System.nanoTime() - badStart) / 1_000_000;
        System.out.printf("  ❌ [共用 commonPool] 本只需 20ms 的轻任务被慢 IO 拖死，实际耗时=%d ms！%n", badCostMs);

        // 2) ✅ 正确实践：在公共池仍阻塞的同时，用自定义业务隔离线程池做并行聚合 + 超时降级
        ExecutorService bizPool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "biz-agg-worker");
            t.setDaemon(true);
            return t;
        });
        try {
            long goodStart = System.nanoTime();
            CompletableFuture<String> itemFuture = CompletableFuture.supplyAsync(() -> {
                sleepQuietly(80);
                return "商品:AI手册";
            }, bizPool);

            CompletableFuture<String> priceFuture = CompletableFuture.supplyAsync(() -> {
                sleepQuietly(120);
                return "价格:¥99";
            }, bizPool);

            // 模拟下游推荐服务故障卡顿 1500ms，配置 250ms 超时自动降级兜底
            CompletableFuture<String> recFuture = CompletableFuture.supplyAsync(() -> {
                sleepQuietly(1500);
                return "个性化推荐";
            }, bizPool)
                    .orTimeout(250, TimeUnit.MILLISECONDS)
                    .exceptionally(ex -> "默认热销兜底(超时触发)");

            // 并行等待全部聚合（总耗时取决于最慢的那个有效分支 ~250ms，而非串行 80+120+1500=1700ms）
            CompletableFuture<String> aggregated = CompletableFuture.allOf(itemFuture, priceFuture, recFuture)
                    .thenApply(v -> String.join(" | ", itemFuture.join(), priceFuture.join(), recFuture.join()));

            String result = aggregated.get();
            long goodCostMs = (System.nanoTime() - goodStart) / 1_000_000;
            System.out.printf("  ✅ [自定义隔离池 + 超时兜底] 聚合结果=[%s], 总耗时=%d ms（不受 commonPool 拥堵与 1500ms 慢下游拖累）%n",
                    result, goodCostMs);
        } finally {
            CompletableFuture.allOf(slowBlockers.toArray(new CompletableFuture[0])).join();
            bizPool.shutdownNow();
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
