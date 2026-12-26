import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A5 · 高并发系统设计与 RPC 底层独立实验台（零外部依赖，JDK 21 直接编译运行）。
 *
 * <p>编译：
 *   javac -encoding utf-8 HighConcurrencyRpcLab.java
 *
 * <p>运行（按需切换 4 组实验或 all 全跑）：
 *   java HighConcurrencyRpcLab seckill     # 实验 1：非原子扣库存严重超卖 vs 模拟 Redis Lua 原子预扣 + 一人一单
 *   java HighConcurrencyRpcLab snowflake   # 实验 2：64-bit 雪花算法高并发压测（20万ID零重复）+ 时钟回拨防护
 *   java HighConcurrencyRpcLab sharding    # 实验 3：分库分表路由 + 基因法（user_id 与 order_id 双维度精确命中同一分片）
 *   java HighConcurrencyRpcLab mini-rpc    # 实验 4：手写 Mini-RPC（动态代理 + 私有二进制帧防粘包 + TCP 远程调用）
 *   java HighConcurrencyRpcLab all         # 依次跑完全部 4 组实验
 */
public class HighConcurrencyRpcLab {

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "all" : args[0].trim().toLowerCase();
        System.out.println("=================================================================");
        System.out.printf("[HighConcurrencyRpcLab] Mode = %s | Java = %s%n",
                mode, System.getProperty("java.version"));
        System.out.println("=================================================================");

        switch (mode) {
            case "seckill" -> runSeckillExperiment();
            case "snowflake" -> runSnowflakeExperiment();
            case "sharding" -> runShardingGeneExperiment();
            case "mini-rpc" -> runMiniRpcExperiment();
            case "all" -> {
                runSeckillExperiment();
                System.out.println();
                runSnowflakeExperiment();
                System.out.println();
                runShardingGeneExperiment();
                System.out.println();
                runMiniRpcExperiment();
            }
            default -> {
                System.out.println("未知模式：" + mode);
                System.out.println("可选参数：seckill | snowflake | sharding | mini-rpc | all");
            }
        }
    }

    // =========================================================================
    // 实验 1：高并发秒杀 —— 非原子“先查后扣”严重超卖 vs Lua 语义单线程原子预扣（含一人一单）
    // =========================================================================
    private static void runSeckillExperiment() throws InterruptedException {
        System.out.println("[实验 1：秒杀扣库存] 初始库存 = 10，50 个并发请求（含重复用户刷单）同时抢购");

        // --- 对照组 A：错误的“先读库存 -> 校验 -> 再扣减”非原子逻辑（线上常见超卖元凶） ---
        int[] unsafeStock = {10};
        AtomicInteger unsafeSuccess = new AtomicInteger();
        ExecutorService poolA = Executors.newFixedThreadPool(50);
        CountDownLatch startA = new CountDownLatch(1);
        CountDownLatch doneA = new CountDownLatch(50);

        for (int i = 0; i < 50; i++) {
            poolA.submit(() -> {
                try {
                    startA.await();
                    // 模拟：先 GET stock > 0，再网络往返后 DECR stock（非原子窗口）
                    if (unsafeStock[0] > 0) {
                        Thread.sleep(5); // 放大微服务/Redis 两次网络 RTT 窗口
                        unsafeStock[0] = unsafeStock[0] - 1;
                        unsafeSuccess.incrementAndGet();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneA.countDown();
                }
            });
        }
        startA.countDown();
        doneA.await(5, TimeUnit.SECONDS);
        poolA.shutdown();
        System.out.printf("  [错误写法 · 先查后扣] 抢购成功人数 = %d，最终剩余库存 = %d  <-- ❌ 严重超卖！%n",
                unsafeSuccess.get(), unsafeStock[0]);

        // --- 对照组 B：模拟 Redis 单线程执行 Lua 脚本（查重 + 判库存 + 扣减 + 记已购 一步原子完成） ---
        AtomicLuaSeckillEngine luaEngine = new AtomicLuaSeckillEngine(10);
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger dupCount = new AtomicInteger();
        AtomicInteger soldOutCount = new AtomicInteger();

        ExecutorService poolB = Executors.newFixedThreadPool(50);
        CountDownLatch startB = new CountDownLatch(1);
        CountDownLatch doneB = new CountDownLatch(50);

        for (int i = 0; i < 50; i++) {
            // 故意制造重复请求：50 个请求来自 25 个用户（每人狂点 2 次）
            final String userId = "user-" + (i % 25 + 1);
            poolB.submit(() -> {
                try {
                    startB.await();
                    int code = luaEngine.evalSeckillLua("sku-iphone16", userId);
                    if (code == 1) {
                        okCount.incrementAndGet();
                    } else if (code == -1) {
                        dupCount.incrementAndGet();
                    } else {
                        soldOutCount.incrementAndGet();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneB.countDown();
                }
            });
        }
        startB.countDown();
        doneB.await(5, TimeUnit.SECONDS);
        poolB.shutdown();
        System.out.printf("  [正确写法 · Lua 原子脚本] 成功抢到 = %d，重复下单拦截 = %d，售罄拦截 = %d，剩余库存 = %d  <-- ✅ 零超卖且一人一单！%n",
                okCount.get(), dupCount.get(), soldOutCount.get(), luaEngine.remainingStock());
    }

    /**
     * 模拟 Redis 单线程执行 Lua 脚本的原子语义：
     * 返回值约定：1 = 预扣成功，-1 = 重复下单，0 = 库存不足。
     */
    static final class AtomicLuaSeckillEngine {
        private int stock;
        private final Set<String> boughtUsers = new HashSet<>();

        AtomicLuaSeckillEngine(int initialStock) {
            this.stock = initialStock;
        }

        // synchronized 等价于 Redis 单线程事件循环串行执行整段 Lua 脚本，中间绝不被其他命令插队
        synchronized int evalSeckillLua(String skuKey, String userId) {
            if (boughtUsers.contains(userId)) {
                return -1; // SISMEMBER 命中 -> 拦截一人多单
            }
            if (stock <= 0) {
                return 0;  // GET stock <= 0 -> 库存售罄
            }
            stock--;                // DECR stock
            boughtUsers.add(userId); // SADD boughtUsers userId
            return 1;
        }

        synchronized int remainingStock() {
            return stock;
        }
    }

    // =========================================================================
    // 实验 2：分布式 ID —— 64-bit 雪花算法（Snowflake）并发压测 + 时钟回拨防护
    // =========================================================================
    private static void runSnowflakeExperiment() throws InterruptedException {
        System.out.println("[实验 2：雪花算法 Snowflake] 8 线程并发生成 200,000 个分布式 ID + 演示时钟回拨处理");

        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(3, 7);
        int threads = 8;
        int perThread = 25_000;
        int total = threads * perThread;
        Set<Long> uniqueIds = ConcurrentHashMap.newKeySet(total);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);

        long t0 = System.nanoTime();
        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    for (int j = 0; j < perThread; j++) {
                        uniqueIds.add(generator.nextId());
                    }
                } finally {
                    latch.countDown();
                }
            });
        }
        latch.await(10, TimeUnit.SECONDS);
        pool.shutdown();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

        long sampleId = generator.nextId();
        System.out.printf("  并发生成总数 = %d，去重后数量 = %d（冲突数 = %d），总耗时 = %d ms%n",
                total, uniqueIds.size(), total - uniqueIds.size(), elapsedMs);
        System.out.println("  样本 ID 拆解：" + SnowflakeIdGenerator.explain(sampleId));

        // 演示时钟回拨：模拟 NTP 校时把系统时钟回调了 3ms（微小回拨 -> 自旋等待追平）与 500ms（大幅回拨 -> 快速失败告警）
        generator.simulateLastTimestampAhead(3);
        long recoveredId = generator.nextId();
        System.out.printf("  [微小回拨 3ms] 自动等待追平成功，继续产出单调递增 ID = %d%n", recoveredId);

        generator.simulateLastTimestampAhead(500);
        try {
            generator.nextId();
        } catch (IllegalStateException ex) {
            System.out.println("  [大幅回拨 500ms] 触发熔断保护 -> " + ex.getMessage());
        }
    }

    /**
     * 标准 64-bit Snowflake 结构：
     * 1 bit 符号位(恒0) | 41 bit 毫秒时间戳差(可用69年) | 5 bit 机房ID(0~31) | 5 bit 机器ID(0~31) | 12 bit 毫秒内序列(每毫秒4096个)
     */
    static final class SnowflakeIdGenerator {
        private static final long EPOCH = 1704067200000L; // 2024-01-01 00:00:00 UTC
        private static final long DATACENTER_BITS = 5L;
        private static final long WORKER_BITS = 5L;
        private static final long SEQUENCE_BITS = 12L;
        private static final long MAX_SEQUENCE = ~(-1L << SEQUENCE_BITS); // 4095
        private static final long MAX_TOLERATE_BACKWARD_MS = 10L;         // 10ms 内微小回拨选择等待

        private static final long WORKER_SHIFT = SEQUENCE_BITS;
        private static final long DATACENTER_SHIFT = SEQUENCE_BITS + WORKER_BITS;
        private static final long TIMESTAMP_SHIFT = SEQUENCE_BITS + WORKER_BITS + DATACENTER_BITS;

        private final long datacenterId;
        private final long workerId;
        private long lastTimestamp = -1L;
        private long sequence = 0L;

        SnowflakeIdGenerator(long datacenterId, long workerId) {
            if (datacenterId < 0 || datacenterId > 31 || workerId < 0 || workerId > 31) {
                throw new IllegalArgumentException("datacenterId / workerId 必须在 0~31 之间");
            }
            this.datacenterId = datacenterId;
            this.workerId = workerId;
        }

        synchronized long nextId() {
            long now = System.currentTimeMillis();
            if (now < lastTimestamp) {
                long offset = lastTimestamp - now;
                if (offset <= MAX_TOLERATE_BACKWARD_MS) {
                    // 策略 1：微小回拨（如 NTP 几毫秒抖动）等待时钟追上
                    try {
                        Thread.sleep(offset + 1);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    now = System.currentTimeMillis();
                }
                if (now < lastTimestamp) {
                    // 策略 2：大幅回拨拒绝发号，避免生成重复 ID（生产可配合备用 workerId 或摘流告警）
                    throw new IllegalStateException("检测到严重时钟回拨 " + (lastTimestamp - now)
                            + "ms，拒绝发号（生产建议切备用 workerId 或上报监控摘流）");
                }
            }

            if (now == lastTimestamp) {
                sequence = (sequence + 1) & MAX_SEQUENCE;
                if (sequence == 0) {
                    // 当前毫秒 4096 个序号已耗尽，自旋等到下一毫秒
                    while ((now = System.currentTimeMillis()) <= lastTimestamp) {
                        Thread.onSpinWait();
                    }
                }
            } else {
                sequence = 0L;
            }
            lastTimestamp = now;

            return ((now - EPOCH) << TIMESTAMP_SHIFT)
                    | (datacenterId << DATACENTER_SHIFT)
                    | (workerId << WORKER_SHIFT)
                    | sequence;
        }

        synchronized void simulateLastTimestampAhead(long ms) {
            this.lastTimestamp = System.currentTimeMillis() + ms;
        }

        static String explain(long id) {
            long tsDiff = id >>> TIMESTAMP_SHIFT;
            long dc = (id >>> DATACENTER_SHIFT) & 0x1FL;
            long worker = (id >>> WORKER_SHIFT) & 0x1FL;
            long seq = id & MAX_SEQUENCE;
            return String.format("id=%d (64-bit) => tsOffset=%dms | dc=%d | worker=%d | seq=%d",
                    id, tsDiff, dc, worker, seq);
        }
    }

    // =========================================================================
    // 实验 3：分库分表深水区 —— 基因法（让 user_id 与 order_id 两个维度精确落同一分片）
    // =========================================================================
    private static void runShardingGeneExperiment() {
        System.out.println("[实验 3：分库分表基因法] 规划 4 库 × 每库 4 表 = 共 16 个分片（4 bit 基因位）");

        // 基因位 = log2(16) = 4 bit（低 4 位决定落入 0~15 号分片中的哪一个）
        final int totalShards = 16;
        final int tablesPerDb = 4;
        final int geneBits = 4;
        final long geneMask = totalShards - 1; // 0b1111 = 15

        SnowflakeIdGenerator baseIdGen = new SnowflakeIdGenerator(1, 1);
        long[] testUsers = {10001L, 20086L, 952703L, 888888L};

        for (long userId : testUsers) {
            // 1. 生成普通订单号，并把 userId 的低 4 位“基因”植入 orderId 的低 4 位
            long rawSeq = baseIdGen.nextId() >>> geneBits; // 腾出低 4 位空间
            long userGene = userId & geneMask;
            long geneOrderId = (rawSeq << geneBits) | userGene;

            // 2. 分别按 userId 和按 geneOrderId 做取模路由
            int shardByUser = (int) (userId & geneMask);
            int shardByOrder = (int) (geneOrderId & geneMask);

            int dbIdx = shardByOrder / tablesPerDb;
            int tableIdx = shardByOrder % tablesPerDb;

            System.out.printf("  userId=%-7d -> geneOrderId=%d | 按userId路由=分片%02d | 按orderId路由=分片%02d -> ds_%d.t_order_%d (一致=%s)%n",
                    userId, geneOrderId, shardByUser, shardByOrder, dbIdx, tableIdx,
                    shardByUser == shardByOrder ? "✅ 0广播" : "❌ 错位");
        }
    }

    // =========================================================================
    // 实验 4：RPC 底层原理 —— 手写极简 Mini-RPC（动态代理 + 二进制帧协议 + TCP 长连接）
    // =========================================================================
    public interface InventoryRpcService {
        String reserveStock(String skuId, int quantity);
    }

    static final class InventoryRpcServiceImpl implements InventoryRpcService {
        private final AtomicLong seq = new AtomicLong(1000);

        @Override
        public String reserveStock(String skuId, int quantity) {
            return String.format("RESERVED[tx=%d, sku=%s, qty=%d, status=OK]",
                    seq.incrementAndGet(), skuId, quantity);
        }
    }

    /**
     * 自定义二进制帧协议（与 Dubbo / Netty LengthFieldBasedFrameDecoder 同理，彻底解决 TCP 粘包/拆包）：
     * +------------------+------------------+------------------+---------------------+
     * | Magic (4 bytes)  | Version (1 byte) | BodyLen (4 bytes)| Payload (UTF-8 JSON)|
     * |    0xCAFEBABE    |       0x01       |     int32        |    N bytes          |
     * +------------------+------------------+------------------+---------------------+
     */
    static final class MiniRpcProtocol {
        static final int MAGIC = 0xCAFEBABE;
        static final byte VERSION = 1;

        static void writeFrame(DataOutputStream out, String payload) throws IOException {
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeInt(bytes.length);
            out.write(bytes);
            out.flush();
        }

        static String readFrame(DataInputStream in) throws IOException {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("非法协议魔数: 0x" + Integer.toHexString(magic));
            }
            byte version = in.readByte();
            if (version != VERSION) {
                throw new IOException("不支持的协议版本: " + version);
            }
            int bodyLen = in.readInt();
            byte[] body = new byte[bodyLen];
            in.readFully(body); // 严格读满 bodyLen 字节，天然杜绝粘包/半包
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private static void runMiniRpcExperiment() throws Exception {
        System.out.println("[实验 4：手写 Mini-RPC 底层] JDK 动态代理 + 自定义二进制帧协议 + 本地 TCP 长连接复用");

        // 1. 服务注册表（模拟 Dubbo Provider 本地 Exporter 映射表）
        Map<String, Object> serviceRegistry = new HashMap<>();
        serviceRegistry.put(InventoryRpcService.class.getName(), new InventoryRpcServiceImpl());

        // 2. 启动 Mini-RPC Server（端口 0 让操作系统随机分配空闲端口，绝不冲突）
        try (ServerSocket serverSocket = new ServerSocket(0)) {
            int port = serverSocket.getLocalPort();
            ExecutorService serverPool = Executors.newSingleThreadExecutor();
            serverPool.submit(() -> {
                try (Socket conn = serverSocket.accept();
                     DataInputStream in = new DataInputStream(conn.getInputStream());
                     DataOutputStream out = new DataOutputStream(conn.getOutputStream())) {
                    // 同一条 TCP 长连接循环处理多笔请求（避免 HTTP/1.1 反复建连开销）
                    while (true) {
                        String reqPayload;
                        try {
                            reqPayload = MiniRpcProtocol.readFrame(in);
                        } catch (EOFException eof) {
                            break; // 客户端正常关闭连接
                        }
                        // 极简报文格式：serviceName|methodName|arg0|arg1
                        String[] parts = reqPayload.split("\\|");
                        String serviceName = parts[0];
                        String methodName = parts[1];
                        String skuId = parts[2];
                        int qty = Integer.parseInt(parts[3]);

                        Object target = serviceRegistry.get(serviceName);
                        Object result = target.getClass()
                                .getMethod(methodName, String.class, int.class)
                                .invoke(target, skuId, qty);
                        MiniRpcProtocol.writeFrame(out, String.valueOf(result));
                    }
                } catch (Exception e) {
                    System.err.println("  [Mini-RPC Server 异常] " + e.getMessage());
                }
            });

            // 3. 客户端基于一条长连接 + JDK 动态代理，把“远程网络调用”伪装成普通本地接口调用
            try (Socket clientSocket = new Socket("127.0.0.1", port);
                 DataOutputStream out = new DataOutputStream(clientSocket.getOutputStream());
                 DataInputStream in = new DataInputStream(clientSocket.getInputStream())) {

                InventoryRpcService proxy = (InventoryRpcService) Proxy.newProxyInstance(
                        InventoryRpcService.class.getClassLoader(),
                        new Class<?>[]{InventoryRpcService.class},
                        (p, method, methodArgs) -> {
                            long startNs = System.nanoTime();
                            String req = InventoryRpcService.class.getName() + "|" + method.getName()
                                    + "|" + methodArgs[0] + "|" + methodArgs[1];
                            MiniRpcProtocol.writeFrame(out, req);
                            String resp = MiniRpcProtocol.readFrame(in);
                            long costUs = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNs);
                            System.out.printf("  [RPC Client 透明代理] 127.0.0.1:%d | 帧长度=%dB | 往返耗时=%dμs | 返回=%s%n",
                                    port, 9 + req.getBytes(StandardCharsets.UTF_8).length, costUs, resp);
                            return resp;
                        }
                );

                // 业务代码完全感知不到 Socket、序列化和二进制拆包，就像调本地方法一样连续调用 3 次
                List<String> results = new ArrayList<>();
                results.add(proxy.reserveStock("SKU-GPU-4090", 2));
                results.add(proxy.reserveStock("SKU-AI-AGENT-PRO", 1));
                results.add(proxy.reserveStock("SKU-REDIS-BOOK", 5));
                System.out.printf("  单条 TCP 长连接连续完成 %d 次远程方法调用，业务代码零网络侵入！%n", results.size());
            } finally {
                serverPool.shutdownNow();
            }
        }
    }
}
