import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A7 · 网络底层、IO 多路复用（Selector/epoll）与零拷贝独立实验台（零外部依赖，JDK 21 直接运行）。
 *
 * <p>编译：
 *   javac -encoding utf-8 NetworkNettyLab.java
 *
 * <p>运行：
 *   java NetworkNettyLab sticky        # 实验 1：亲眼复现 TCP 粘包现象 vs 4 字节定长头精准拆包
 *   java NetworkNettyLab nio-selector  # 实验 2：单线程 NIO Selector(epoll/WEPoll) 扛 20 个并发长连接
 *   java NetworkNettyLab zero-copy     # 实验 3：32MB 文件实测传统 4 次拷贝 vs transferTo 零拷贝 vs DirectBuffer
 *   java NetworkNettyLab all           # 依次跑完全部 3 组实验
 */
public class NetworkNettyLab {

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "all" : args[0].trim().toLowerCase();
        System.out.println("=================================================================");
        System.out.printf("[NetworkNettyLab] Mode = %s | Java = %s | OS = %s%n",
                mode, System.getProperty("java.version"), System.getProperty("os.name"));
        System.out.println("=================================================================");

        switch (mode) {
            case "sticky" -> runStickyPacketExperiment();
            case "nio-selector" -> runNioSelectorExperiment();
            case "zero-copy" -> runZeroCopyExperiment();
            case "all" -> {
                runStickyPacketExperiment();
                System.out.println();
                runNioSelectorExperiment();
                System.out.println();
                runZeroCopyExperiment();
            }
            default -> {
                System.out.println("未知模式：" + mode);
                System.out.println("可选参数：sticky | nio-selector | zero-copy | all");
            }
        }
    }

    // =========================================================================
    // 实验 1：TCP 粘包现场复现 vs 定长帧头（LengthField）精准拆包
    // =========================================================================
    private static void runStickyPacketExperiment() throws Exception {
        System.out.println("[实验 1：TCP 粘包复现 vs 定长帧头拆包] 客户端连续发送 50 条短消息");

        // --- 对照组 A：裸 TCP 字节流直接 write，接收端直接 read -> 发生明显粘包 ---
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            AtomicInteger rawReadCalls = new AtomicInteger();
            AtomicInteger maxStuckMsgs = new AtomicInteger();
            String[] sampleStuckChunk = {""};
            CountDownLatch doneA = new CountDownLatch(1);

            Thread serverThread = new Thread(() -> {
                try (Socket conn = server.accept(); InputStream in = conn.getInputStream()) {
                    // 故意微停 15ms 模拟服务端繁忙，让内核接收缓冲区积攒多个 TCP 段
                    Thread.sleep(15);
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        int callIdx = rawReadCalls.incrementAndGet();
                        String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                        int msgCountInChunk = chunk.split("MSG#").length - 1;
                        maxStuckMsgs.accumulateAndGet(msgCountInChunk, Math::max);
                        if (callIdx == 1) {
                            sampleStuckChunk[0] = chunk.length() > 72 ? chunk.substring(0, 72) + "..." : chunk;
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    doneA.countDown();
                }
            });
            serverThread.start();

            try (Socket client = new Socket("127.0.0.1", port); OutputStream out = client.getOutputStream()) {
                for (int i = 1; i <= 50; i++) {
                    out.write(String.format("MSG#%02d|", i).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
            doneA.await(5, TimeUnit.SECONDS);
            System.out.printf("  [裸 TCP 字节流] 发送 50 次，服务端仅 read() 了 %d 次，单次最多粘连 %d 条！首块样例: \"%s\"%n",
                    rawReadCalls.get(), maxStuckMsgs.get(), sampleStuckChunk[0]);
        }

        // --- 对照组 B：Netty LengthFieldBasedFrameDecoder 同理 —— [4字节长度头 + Body] ---
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            AtomicInteger decodedFrames = new AtomicInteger();
            CountDownLatch doneB = new CountDownLatch(1);

            Thread serverThread = new Thread(() -> {
                try (Socket conn = server.accept(); DataInputStream in = new DataInputStream(conn.getInputStream())) {
                    Thread.sleep(15);
                    for (int i = 0; i < 50; i++) {
                        int len = in.readInt();          // ① 先读 4 字节精确长度
                        byte[] body = new byte[len];
                        in.readFully(body);              // ② 严格读满 len 字节，100% 精准切分边界
                        decodedFrames.incrementAndGet();
                    }
                } catch (Exception ignored) {
                } finally {
                    doneB.countDown();
                }
            });
            serverThread.start();

            try (Socket client = new Socket("127.0.0.1", port); DataOutputStream out = new DataOutputStream(client.getOutputStream())) {
                for (int i = 1; i <= 50; i++) {
                    byte[] payload = String.format("MSG#%02d", i).getBytes(StandardCharsets.UTF_8);
                    out.writeInt(payload.length);
                    out.write(payload);
                }
                out.flush();
            }
            doneB.await(5, TimeUnit.SECONDS);
            System.out.printf("  [4B 长度头协议帧] 发送 50 条，服务端完整精准解码 = %d 条（0 粘包、0 半包）✅%n",
                    decodedFrames.get());
        }
    }

    // =========================================================================
    // 实验 2：单线程 Java NIO Selector（底层 epoll / WEPoll）Reactor 服务端
    // =========================================================================
    private static void runNioSelectorExperiment() throws Exception {
        System.out.println("[实验 2：NIO Selector 多路复用 Reactor] 仅用 1 条服务端 IO 线程同时服务 20 个并发长连接");

        AtomicBoolean running = new AtomicBoolean(true);
        AtomicInteger handledRequests = new AtomicInteger();
        AtomicInteger selectorWakeups = new AtomicInteger();
        CountDownLatch serverReady = new CountDownLatch(1);
        int[] portHolder = {0};

        // 1 条 Reactor IO 线程包办所有连接接入（OP_ACCEPT）与数据读写（OP_READ）
        Thread reactorThread = new Thread(() -> {
            try (Selector selector = Selector.open();
                 ServerSocketChannel ssc = ServerSocketChannel.open()) {
                ssc.configureBlocking(false); // NIO 核心：必须非阻塞！
                ssc.bind(new InetSocketAddress("127.0.0.1", 0));
                portHolder[0] = ((InetSocketAddress) ssc.getLocalAddress()).getPort();
                ssc.register(selector, SelectionKey.OP_ACCEPT);
                System.out.println("  底层 Selector 驱动实现 = " + selector.provider().getClass().getName());
                serverReady.countDown();

                ByteBuffer readBuf = ByteBuffer.allocate(256);
                while (running.get()) {
                    int readyCount = selector.select(200);
                    if (readyCount == 0) {
                        continue;
                    }
                    selectorWakeups.incrementAndGet();
                    Set<SelectionKey> keys = selector.selectedKeys();
                    Iterator<SelectionKey> it = keys.iterator();
                    while (it.hasNext()) {
                        SelectionKey key = it.next();
                        it.remove(); // 务必移除，避免重复处理旧就绪事件！
                        if (!key.isValid()) {
                            continue;
                        }
                        if (key.isAcceptable()) {
                            SocketChannel ch = ssc.accept();
                            ch.configureBlocking(false);
                            ch.register(selector, SelectionKey.OP_READ);
                        } else if (key.isReadable()) {
                            SocketChannel ch = (SocketChannel) key.channel();
                            readBuf.clear();
                            int bytes = ch.read(readBuf);
                            if (bytes <= 0) {
                                ch.close();
                                continue;
                            }
                            readBuf.flip();
                            String msg = StandardCharsets.UTF_8.decode(readBuf).toString().trim();
                            String reply = "ACK:" + msg + "\n";
                            ch.write(ByteBuffer.wrap(reply.getBytes(StandardCharsets.UTF_8)));
                            handledRequests.incrementAndGet();
                        }
                    }
                }
            } catch (IOException e) {
                System.err.println("  [Reactor 异常] " + e.getMessage());
            }
        }, "mini-netty-eventloop-1");
        reactorThread.start();
        serverReady.await(5, TimeUnit.SECONDS);

        // 20 个并发长连接客户端，每条连接各发 3 次请求（共 60 次 IO 交互）
        int clientCount = 20;
        int roundsPerClient = 3;
        ExecutorService clientPool = Executors.newFixedThreadPool(clientCount);
        CountDownLatch allDone = new CountDownLatch(clientCount);
        AtomicInteger ackOk = new AtomicInteger();

        long t0 = System.nanoTime();
        for (int c = 1; c <= clientCount; c++) {
            final int cid = c;
            clientPool.submit(() -> {
                try (Socket s = new Socket("127.0.0.1", portHolder[0]);
                     OutputStream out = s.getOutputStream();
                     InputStream in = s.getInputStream()) {
                    byte[] respBuf = new byte[128];
                    for (int r = 1; r <= roundsPerClient; r++) {
                        String req = "client-" + cid + "-req-" + r + "\n";
                        out.write(req.getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        int n = in.read(respBuf);
                        if (n > 0 && new String(respBuf, 0, n, StandardCharsets.UTF_8).startsWith("ACK:")) {
                            ackOk.incrementAndGet();
                        }
                    }
                } catch (IOException ignored) {
                } finally {
                    allDone.countDown();
                }
            });
        }
        allDone.await(10, TimeUnit.SECONDS);
        long costMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        running.set(false);
        clientPool.shutdown();
        reactorThread.join(2000);

        System.out.printf("  服务端 IO 线程数 = 1 | 并发长连接 = %d | 完成请求 = %d/%d | Selector 唤醒次数 = %d | 总耗时 = %d ms ✅%n",
                clientCount, ackOk.get(), clientCount * roundsPerClient, selectorWakeups.get(), costMs);
    }

    // =========================================================================
    // 实验 3：零拷贝（FileChannel.transferTo / DirectByteBuffer vs 传统 Heap 流拷贝）
    // =========================================================================
    private static void runZeroCopyExperiment() throws Exception {
        final int sizeMb = 32;
        System.out.printf("[实验 3：零拷贝对比] 在系统临时目录构造 %dMB 文件，对比 3 种拷贝方式耗时（测完自动删除临时文件）%n", sizeMb);

        Path src = Files.createTempFile("a7-zerocopy-src-", ".bin");
        Path dstBio = Files.createTempFile("a7-zerocopy-bio-", ".bin");
        Path dstDirect = Files.createTempFile("a7-zerocopy-direct-", ".bin");
        Path dstTransfer = Files.createTempFile("a7-zerocopy-transfer-", ".bin");

        try {
            // 构造 32MB 测试源文件
            byte[] block = new byte[1024 * 1024];
            for (int i = 0; i < block.length; i++) {
                block[i] = (byte) (i & 0xFF);
            }
            try (OutputStream os = Files.newOutputStream(src)) {
                for (int m = 0; m < sizeMb; m++) {
                    os.write(block);
                }
            }

            // 方式 A：传统 BIO Heap byte[] 拷贝（内核 -> 用户态 JVM 堆 -> 内核，4 次拷贝 + 多次上下文切换）
            long t1 = System.nanoTime();
            try (InputStream in = new FileInputStream(src.toFile());
                 OutputStream out = new FileOutputStream(dstBio.toFile())) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
            long bioMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t1);

            // 方式 B：NIO 堆外直接内存 DirectByteBuffer（减少一次 JVM Heap <-> Native 拷贝）
            long t2 = System.nanoTime();
            try (FileChannel inCh = FileChannel.open(src, StandardOpenOption.READ);
                 FileChannel outCh = FileChannel.open(dstDirect, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer directBuf = ByteBuffer.allocateDirect(64 * 1024);
                while (inCh.read(directBuf) != -1) {
                    directBuf.flip();
                    while (directBuf.hasRemaining()) {
                        outCh.write(directBuf);
                    }
                    directBuf.clear();
                }
            }
            long directMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t2);

            // 方式 C：FileChannel.transferTo 零拷贝（Linux 对应 sendfile / Netty DefaultFileRegion，数据不经过用户态）
            long t3 = System.nanoTime();
            try (FileChannel inCh = FileChannel.open(src, StandardOpenOption.READ);
                 FileChannel outCh = FileChannel.open(dstTransfer, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                long totalSize = inCh.size();
                long pos = 0;
                while (pos < totalSize) {
                    pos += inCh.transferTo(pos, totalSize - pos, outCh);
                }
            }
            long transferMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t3);

            System.out.printf("  1. 传统 BIO byte[] 拷贝 (用户态中转)  : %d ms (目标大小=%dB)%n", bioMs, Files.size(dstBio));
            System.out.printf("  2. NIO DirectByteBuffer (堆外直接内存): %d ms (目标大小=%dB)%n", directMs, Files.size(dstDirect));
            System.out.printf("  3. FileChannel.transferTo (OS 零拷贝) : %d ms (目标大小=%dB) ✅%n", transferMs, Files.size(dstTransfer));
        } finally {
            Files.deleteIfExists(src);
            Files.deleteIfExists(dstBio);
            Files.deleteIfExists(dstDirect);
            Files.deleteIfExists(dstTransfer);
        }
    }
}
