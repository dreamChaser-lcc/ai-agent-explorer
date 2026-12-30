import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * HTTP 04B 课配套实验：零依赖「真实 RFC 6455 WebSocket 协议握手/帧解析 + 集群不丢消息架构」实验台。
 *
 * <p>包含三组硬核实测（默认运行 {@code all}，也可传 {@code rfc} / {@code cluster} / {@code reliable} 单跑）：</p>
 * <ol>
 *   <li><b>rfc（真协议握手与帧解码）</b>：手写标准 RFC 6455 服务端，用 JDK 21 官方标准
 *       {@link java.net.http.HttpClient#newWebSocketBuilder()} 真实连接，打印 HTTP {@code 101 Switching Protocols}
 *       升级、{@code Sec-WebSocket-Accept} 计算、客户端掩码文本帧（Opcode 0x1）、Ping/Pong（0x9/0xA）心跳与优雅关闭（0x8）；</li>
 *   <li><b>cluster（复现职场 50% 丢消息与多标签页误删 vs 集群修复）</b>：直观对照“单机 Map + 粗暴 remove(userId)”的灾难现场
 *       vs “Redis Pub/Sub 集群广播 + CopyOnWriteArraySet 多端管理”的 100% 精准送达；</li>
 *   <li><b>reliable（闪断空窗期 0 丢消息闭环）</b>：演示大厂 IM 通用的“递增 seq 落库 + WS 实时推 + 断线 HTTP 凭 lastMsgId 增量补拉 + 幂等去重”三板斧。</li>
 * </ol>
 *
 * <p>运行方式（Windows PowerShell 5.1）：</p>
 * <pre>
 * cd d:\project\lcc-github\ai-agent-explorer\example-java
 * javac -encoding utf-8 WebSocketDeepDiveLab.java
 * java WebSocketDeepDiveLab all
 * </pre>
 */
public class WebSocketDeepDiveLab {

    /** RFC 6455 规范写死的魔术 GUID，用于计算握手防伪校验头 Sec-WebSocket-Accept */
    private static final String WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0].toLowerCase() : "all";
        switch (mode) {
            case "rfc" -> runRealRfc6455HandshakeAndFrames();
            case "cluster" -> runClusterAndMultiTabComparison();
            case "reliable" -> runReconnectPullAndAckClosure();
            case "all" -> {
                runRealRfc6455HandshakeAndFrames();
                runClusterAndMultiTabComparison();
                runReconnectPullAndAckClosure();
            }
            default -> System.out.println("用法: java WebSocketDeepDiveLab [rfc|cluster|reliable|all]");
        }
    }

    // =========================================================================
    // 实验 1：真实 RFC 6455 WebSocket 握手（101）+ 二进制帧头/掩码解析 + Ping/Pong 心跳
    // =========================================================================

    private static void runRealRfc6455HandshakeAndFrames() throws Exception {
        System.out.println("======================================================================");
        System.out.println("[实验 1] 真实 RFC 6455 握手（HTTP 101 升级）+ 二进制数据帧解析 + Ping/Pong");
        System.out.println("======================================================================");

        CountDownLatch serverDone = new CountDownLatch(1);
        try (ServerSocket serverSocket = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = serverSocket.getLocalPort();
            Thread serverThread = new Thread(() -> runMiniRfc6455Server(serverSocket, serverDone), "mini-ws-server");
            serverThread.setDaemon(true);
            serverThread.start();

            CountDownLatch gotText = new CountDownLatch(1);
            CountDownLatch gotPong = new CountDownLatch(1);
            CountDownLatch gotClose = new CountDownLatch(1);

            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
            WebSocket ws = client.newWebSocketBuilder()
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/chat"), new WebSocket.Listener() {
                        @Override
                        public void onOpen(WebSocket webSocket) {
                            System.out.println("  [JDK标准客户端] 握手成功！TCP 已升级为 WebSocket 全双工二进制通道");
                            webSocket.request(10);
                        }

                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            System.out.println("  [JDK标准客户端] 收到服务端主动推送的文本帧: \"" + data + "\"");
                            gotText.countDown();
                            return CompletableFuture.completedFuture(null);
                        }

                        @Override
                        public CompletionStage<?> onPong(WebSocket webSocket, ByteBuffer message) {
                            String payload = StandardCharsets.UTF_8.decode(message).toString();
                            System.out.println("  [JDK标准客户端] 收到服务端 Pong 保活回包 (Opcode=0xA): \"" + payload + "\"");
                            gotPong.countDown();
                            return CompletableFuture.completedFuture(null);
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                            System.out.println("  [JDK标准客户端] 收到服务端 Close 确认帧: code=" + statusCode + " reason=\"" + reason + "\"");
                            gotClose.countDown();
                            return CompletableFuture.completedFuture(null);
                        }
                    }).get(5, TimeUnit.SECONDS);

            // 1) 发送文本帧（Opcode 0x1）
            ws.sendText("hello-websocket", true).join();
            gotText.await(3, TimeUnit.SECONDS);

            // 2) 发送原生 Ping 控制帧（Opcode 0x9）测试心跳保活
            ws.sendPing(ByteBuffer.wrap("hb-01".getBytes(StandardCharsets.UTF_8))).join();
            gotPong.await(3, TimeUnit.SECONDS);

            // 3) 发起正常关闭（Opcode 0x8, 1000 Normal Closure）
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join();
            gotClose.await(3, TimeUnit.SECONDS);
            serverDone.await(3, TimeUnit.SECONDS);
        }
    }

    private static void runMiniRfc6455Server(ServerSocket serverSocket, CountDownLatch done) {
        try (Socket socket = serverSocket.accept()) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            // 步骤 A：按普通 HTTP/1.1 解析升级握手请求头，提取 Sec-WebSocket-Key
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            String reqLine = reader.readLine();
            String wsKey = null;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("sec-websocket-key:")) {
                    wsKey = line.substring(line.indexOf(':') + 1).trim();
                }
            }
            String accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1")
                            .digest((wsKey + WS_MAGIC_GUID).getBytes(StandardCharsets.US_ASCII)));
            System.out.println("  [RFC6455服务端] 收到 HTTP 升级请求: " + reqLine);
            System.out.println("  [RFC6455服务端] 收到 Sec-WebSocket-Key=" + wsKey + " -> 算出 Accept=" + accept);

            // 步骤 B：回发 HTTP 101 Switching Protocols 完成协议切换！
            String handshakeResp = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            out.write(handshakeResp.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            System.out.println("  [RFC6455服务端] 已返回 HTTP/1.1 101 Switching Protocols，切换至二进制帧循环");

            // 注意：BufferedReader 仅用于读完 HTTP 握手空行；客户端收到 101 才会发第一帧，故底层流无预读冲突
            while (true) {
                int b1 = in.read();
                int b2 = in.read();
                if (b1 == -1 || b2 == -1) {
                    break;
                }
                boolean fin = (b1 & 0x80) != 0;
                int opcode = b1 & 0x0F;
                boolean masked = (b2 & 0x80) != 0;
                int payloadLen = b2 & 0x7F; // 本实验短帧 < 126B，帧头仅 2B (+4B 客户端掩码)

                byte[] maskKey = new byte[4];
                if (masked) {
                    readFully(in, maskKey);
                }
                byte[] payload = new byte[payloadLen];
                readFully(in, payload);
                if (masked) {
                    // RFC 6455 规定：客户端 -> 服务端所有帧必须做 4 字节 XOR 掩码防老旧代理缓存投毒
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] = (byte) (payload[i] ^ maskKey[i % 4]);
                    }
                }

                if (opcode == 0x1) { // 文本帧
                    String text = new String(payload, StandardCharsets.UTF_8);
                    System.out.printf("  [RFC6455服务端] 解码二进制帧: FIN=%s | Opcode=0x%X(TEXT) | MASKED=%s | Len=%dB | 原文=\"%s\"%n",
                            fin, opcode, masked, payloadLen, text);
                    sendServerFrame(out, 0x1, ("ACK:" + text).getBytes(StandardCharsets.UTF_8));
                } else if (opcode == 0x9) { // Ping 帧
                    String hb = new String(payload, StandardCharsets.UTF_8);
                    System.out.printf("  [RFC6455服务端] 收到心跳 Ping (Opcode=0x9, Len=%dB, \"%s\") -> 立即回复 Pong (0xA)%n",
                            payloadLen, hb);
                    sendServerFrame(out, 0xA, payload);
                } else if (opcode == 0x8) { // Close 帧
                    int code = payload.length >= 2 ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF) : 1000;
                    String reason = payload.length > 2
                            ? new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8) : "";
                    System.out.printf("  [RFC6455服务端] 收到关闭帧 (Opcode=0x8, code=%d, reason=\"%s\") -> 回发 Close 帧收尾%n",
                            code, reason);
                    sendServerFrame(out, 0x8, payload);
                    break;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            done.countDown();
        }
    }

    /** 服务端发送给客户端的数据帧不加掩码：最小帧头仅 2 字节 [0x80|opcode, len] + payload */
    private static void sendServerFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        out.write(0x80 | opcode);
        out.write(payload.length); // 演示载荷 < 126B
        out.write(payload);
        out.flush();
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n == -1) {
                throw new IOException("Unexpected EOF");
            }
            off += n;
        }
    }

    // =========================================================================
    // 实验 2：复现职场元凶 1（集群单机 Map 50% 丢消息）& 元凶 5（多标签页误删）vs 修复方案
    // =========================================================================

    record FakeWsSession(String sessionId, String userId, String nodeName, List<String> inbox) {
        void send(String msg) {
            inbox.add(msg);
        }
    }

    private static void runClusterAndMultiTabComparison() {
        System.out.println("\n======================================================================");
        System.out.println("[实验 2] 职场高频故障复现：单机 Map 集群丢消息 & 多标签页误删 vs Pub/Sub 修复");
        System.out.println("======================================================================");

        // --- 反面教材：2 台后端各自维护单机 Map<userId, Session> ---
        Map<String, FakeWsSession> badNodeA = new ConcurrentHashMap<>();
        Map<String, FakeWsSession> badNodeB = new ConcurrentHashMap<>();
        FakeWsSession badTab1 = new FakeWsSession("tab-1", "u1001", "Node-A", new ArrayList<>());
        FakeWsSession badTab2 = new FakeWsSession("tab-2", "u1001", "Node-A", new ArrayList<>());
        badNodeA.put("u1001", badTab1);
        badNodeA.put("u1001", badTab2); // 坑 5a：tab-2 直接覆盖了 tab-1！

        int badDelivered = 0;
        for (int i = 1; i <= 4; i++) {
            String msg = "订单通知#" + i;
            // 模拟业务请求经 Nginx 轮询落到 Node-A(奇数) 与 Node-B(偶数)
            Map<String, FakeWsSession> hitNode = (i % 2 == 1) ? badNodeA : badNodeB;
            FakeWsSession target = hitNode.get("u1001");
            if (target != null) {
                target.send(msg);
                badDelivered++;
            }
        }
        // 坑 5b：用户随手关掉 tab-1，后端 onClose 粗暴执行 map.remove("u1001") -> 连活着的 tab-2 一起删光！
        badNodeA.remove("u1001");
        if (badNodeA.get("u1001") != null) {
            badNodeA.get("u1001").send("关闭tab1后的关键消息#5");
            badDelivered++;
        }
        System.out.printf("  ❌ [错误单机版] 发出 5 条消息 -> tab-2 实收 %d 条（丢了 %d 条！） | tab-2 收到=%s%n",
                badDelivered, 5 - badDelivered, badTab2.inbox());

        // --- 正面生产版：每节点用 ConcurrentHashMap<userId, CopyOnWriteArraySet<Session>> + Redis Pub/Sub 广播 ---
        List<Consumer<String[]>> redisPubSubSubscribers = new CopyOnWriteArrayList<>();
        Map<String, Set<FakeWsSession>> goodNodeA = new ConcurrentHashMap<>();
        Map<String, Set<FakeWsSession>> goodNodeB = new ConcurrentHashMap<>();

        // 两个节点都订阅 Redis 广播频道，收到后只推本机真实在线的 Session 集合
        redisPubSubSubscribers.add(event -> goodNodeA.getOrDefault(event[0], Set.of()).forEach(s -> s.send(event[1])));
        redisPubSubSubscribers.add(event -> goodNodeB.getOrDefault(event[0], Set.of()).forEach(s -> s.send(event[1])));

        FakeWsSession goodTab1 = new FakeWsSession("tab-1", "u1001", "Node-A", new ArrayList<>());
        FakeWsSession goodTab2 = new FakeWsSession("tab-2", "u1001", "Node-B", new ArrayList<>()); // 跨节点连在 Node-B！
        goodNodeA.computeIfAbsent("u1001", k -> new CopyOnWriteArraySet<>()).add(goodTab1);
        goodNodeB.computeIfAbsent("u1001", k -> new CopyOnWriteArraySet<>()).add(goodTab2);

        for (int i = 1; i <= 4; i++) {
            String msg = "订单通知#" + i;
            // 不论业务落在哪台机器，统一 publish 到 Redis Pub/Sub 频道广播！
            for (Consumer<String[]> sub : redisPubSubSubscribers) {
                sub.accept(new String[]{"u1001", msg});
            }
        }
        // 关闭 tab-1 时精准只删 goodTab1 引用，绝不影响活着的 tab-2！
        goodNodeA.getOrDefault("u1001", Set.of()).remove(goodTab1);
        for (Consumer<String[]> sub : redisPubSubSubscribers) {
            sub.accept(new String[]{"u1001", "关闭tab1后的关键消息#5"});
        }
        System.out.printf("  ✅ [生产集群版] 发出 5 条消息 -> 跨节点活着的 tab-2 实收 %d 条（0 丢失！）| tab-2 收到=%s%n",
                goodTab2.inbox().size(), goodTab2.inbox());
    }

    // =========================================================================
    // 实验 3：大厂 IM 零丢消息三板斧（递增 seq 落库 + WS 实时推 + 断线 HTTP 增量补拉 + 去重）
    // =========================================================================

    record ReliableMsg(long seq, String content) {
    }

    private static void runReconnectPullAndAckClosure() {
        System.out.println("\n======================================================================");
        System.out.println("[实验 3] 弱网闪断空窗期 0 丢消息闭环：递增 seq + WS 推送 + HTTP 补拉 + 去重");
        System.out.println("======================================================================");

        List<ReliableMsg> dbMessageLog = new ArrayList<>(); // 服务端持久化消息流水（或 Redis Stream）
        AtomicInteger seqGen = new AtomicInteger(0);
        boolean[] wsOnline = {true};
        Set<Long> clientDedupeSet = new LinkedHashSet<>();  // 客户端按 seq 幂等去重展示列表
        long[] clientLastSeq = {0};

        // 模拟服务端产生业务消息：先落库拿递增 seq，再尝试 WS 实时推送
        Consumer<String> serverEmit = content -> {
            ReliableMsg msg = new ReliableMsg(seqGen.incrementAndGet(), content);
            dbMessageLog.add(msg);
            if (wsOnline[0]) {
                if (clientDedupeSet.add(msg.seq())) {
                    clientLastSeq[0] = Math.max(clientLastSeq[0], msg.seq());
                }
                System.out.println("  [在线实时推] WS 送达 seq=" + msg.seq() + " (\"" + msg.content() + "\") -> 客户端回 ACK");
            } else {
                System.out.println("  [断线空窗期] 客户端离线，WS 推 seq=" + msg.seq() + " (\"" + msg.content()
                        + "\") 未达，但已安全落库等待补拉！");
            }
        };

        // 阶段 1：正常在线接收 seq=1, 2
        serverEmit.accept("任务创建成功");
        serverEmit.accept("大纲规划完成");

        // 阶段 2：用户进电梯闪断 3 秒，期间产生 seq=3, 4, 5
        wsOnline[0] = false;
        serverEmit.accept("文献检索完成");
        serverEmit.accept("报告正文生成");
        serverEmit.accept("质检评分通过");

        // 阶段 3：重连 onopen 触发 -> 立刻调 HTTP GET /api/messages/since?afterSeq=2 补拉空窗消息
        wsOnline[0] = true;
        long since = clientLastSeq[0];
        List<ReliableMsg> missed = dbMessageLog.stream().filter(m -> m.seq() > since).toList();
        System.out.println("  [重连HTTP补拉] onopen 触发 GET /messages?afterSeq=" + since + " -> 补回 " + missed.size() + " 条空窗消息");
        for (ReliableMsg m : missed) {
            if (clientDedupeSet.add(m.seq())) {
                clientLastSeq[0] = Math.max(clientLastSeq[0], m.seq());
            }
        }
        // 模拟服务端超时重发了一条已补拉过的 seq=5 -> 客户端按 seq 幂等去重！
        boolean addedDup = clientDedupeSet.add(5L);
        System.out.println("  [幂等去重检验] 服务端重试再推 seq=5 -> 客户端去重拦截（是否重复展示=" + addedDup + "）");

        // 阶段 4：无缝恢复接收后续实时推送 seq=6
        serverEmit.accept("任务全部完结");
        System.out.println("  ✅ 最终客户端完整消息序（0 丢失、0 重复、严格保序）：" + clientDedupeSet);
    }
}
