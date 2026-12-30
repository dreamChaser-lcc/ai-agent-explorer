import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * HTTP 06 课配套实验：零依赖手写「Mini-Tomcat + Mini-MVC + Mini-AOP」全链路透明透视器。
 *
 * <p><b>为什么写这个实验？</b>
 * 学完 A7 的 IO 多路复用（Selector / epoll）后，很多同学依然不知道“字节流进内存之后，到底发生了什么才跑到我的 Controller 方法”。
 * 本程序用 ~260 行纯 JDK 21 代码，把隐藏在 Tomcat 与 Spring Boot 里的 6 层黑盒全部透明化打印出来：</p>
 * <ol>
 *   <li><b>第 1 层（OS / NIO IO 多路复用）</b>：ServerSocketChannel + Selector（模拟 Tomcat Acceptor + Poller）</li>
 *   <li><b>第 2 层（Worker 线程池移交）</b>：Poller 线程只管 IO，把请求扔进 Worker 线程池跑业务</li>
 *   <li><b>第 3 层（HTTP 协议解析）</b>：按 {@code \r\n\r\n} 把原始 TCP 字节流拆成 Method/Path/Query/Headers</li>
 *   <li><b>第 4 层（Servlet Filter 洋葱链 + ThreadLocal）</b>：MDC 注入 traceId + 鉴权拦截（401 短路）+ finally 清理防串数据</li>
 *   <li><b>第 5 层（DispatcherServlet + 反射路由 + AOP 代理）</b>：查路由表 → 参数解析 → JDK 动态代理计时/事务 → 反射调用 Controller</li>
 *   <li><b>第 6 层（序列化 + 全局异常兜底 + 回写 Socket）</b>：正常转 JSON 200，异常被统一兜底为 400 JSON</li>
 * </ol>
 *
 * <p>运行方式（Windows PowerShell 5.1）：</p>
 * <pre>
 * cd d:\project\lcc-github\ai-agent-explorer\example-java
 * javac -encoding utf-8 HttpRequestLifecycleLab.java
 * java HttpRequestLifecycleLab demo    # 默认：自动发 3 条对照请求（200 正常 / 401 Filter拦截 / 400 全局异常）并退出
 * java HttpRequestLifecycleLab server  # 常驻监听 18090 端口，可用 curl.exe 自行发请求观察
 * </pre>
 */
public class HttpRequestLifecycleLab {

    /** 模拟日志 MDC：每个 Tomcat Worker 线程私有的 traceId 口袋（用完必须在 finally remove！） */
    private static final ThreadLocal<String> TRACE_MDC = new ThreadLocal<>();

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0].toLowerCase() : "demo";
        if ("server".equals(mode)) {
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 18090;
            MiniTomcatServer server = new MiniTomcatServer(port);
            server.startInCurrentThread();
            return;
        }
        runSelfDemo();
    }

    /**
     * 一键自测模式：在随机空闲端口启动 Mini-Tomcat，自动发出 3 条典型对照请求并打印全链路日志。
     */
    private static void runSelfDemo() throws Exception {
        MiniTomcatServer server = new MiniTomcatServer(0);
        Thread pollerThread = new Thread(server::startInCurrentThread, "mini-tomcat-poller");
        pollerThread.setDaemon(true);
        pollerThread.start();
        int port = server.awaitBoundPort();

        System.out.println("======================================================================");
        System.out.println("[Lab] Mini-Tomcat 已启动，监听端口 = " + port + "，准备发出 3 条对照请求");
        System.out.println("======================================================================");

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        // 对照 1：合法请求 —— 完整穿透 6 层（Selector -> Worker -> HTTP解析 -> Filter -> Dispatcher -> AOP -> Controller -> 200）
        sendDemoRequest(client, "实验① 正常 200 全链路穿透",
                "http://127.0.0.1:" + port + "/api/demo/tags?limit=3", "secret-demo");

        // 对照 2：无 Token 请求 —— 在第 4 层 AuthFilter 直接 401 短路，根本不进入 DispatcherServlet 和 Controller
        sendDemoRequest(client, "实验② 无 Token 在 Filter 层 401 短路拦截",
                "http://127.0.0.1:" + port + "/api/demo/tags?limit=3", null);

        // 对照 3：非法参数 —— 穿透到 Controller 抛出异常，被第 6 层全局异常处理器转成 400 JSON，且 finally 照常清理 ThreadLocal
        sendDemoRequest(client, "实验③ 非法参数触发全局异常处理器转 400",
                "http://127.0.0.1:" + port + "/api/demo/tags?limit=-1", "secret-demo");

        server.shutdown();
        System.out.println("\n[Lab] 全部 3 组对照实验完成，Mini-Tomcat 已优雅关闭。");
    }

    private static void sendDemoRequest(HttpClient client, String title, String url, String token) throws Exception {
        System.out.println("\n----------------------------------------------------------------------");
        System.out.println(">>> " + title + " | GET " + url + (token == null ? " (无 Token)" : " (带 X-Demo-Token)"));
        System.out.println("----------------------------------------------------------------------");
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).GET();
        if (token != null) {
            builder.header("X-Demo-Token", token);
        }
        HttpResponse<String> resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        System.out.println("[客户端收到响应] HTTP " + resp.statusCode() + " | Body = " + resp.body());
    }

    // ==================== 自定义极简注解（模拟 Spring MVC @GetMapping / @RequestParam） ====================

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @interface MiniGetMapping {
        String value();
    }

    // ==================== 请求 / 响应模型（模拟 HttpServletRequest / Response） ====================

    record MiniHttpRequest(String method, String path, Map<String, String> queryParams, Map<String, String> headers) {
    }

    static class MiniHttpResponse {
        int status = 200;
        String statusText = "OK";
        String body = "";

        void setJson(int status, String statusText, String body) {
            this.status = status;
            this.statusText = statusText;
            this.body = body;
        }
    }

    // ==================== 第 4 层：Servlet Filter 责任链接口（洋葱模型） ====================

    interface MiniFilter {
        void doFilter(MiniHttpRequest req, MiniHttpResponse resp, MiniFilterChain chain) throws Exception;
    }

    static class MiniFilterChain {
        private final List<MiniFilter> filters;
        private final MiniDispatcherServlet dispatcher;
        private int cursor = 0;

        MiniFilterChain(List<MiniFilter> filters, MiniDispatcherServlet dispatcher) {
            this.filters = filters;
            this.dispatcher = dispatcher;
        }

        void doFilter(MiniHttpRequest req, MiniHttpResponse resp) throws Exception {
            if (cursor < filters.size()) {
                MiniFilter current = filters.get(cursor++);
                current.doFilter(req, resp, this);
            } else {
                // 所有 Filter 放行完毕，正式移交第 5 层 DispatcherServlet！
                dispatcher.doDispatch(req, resp);
            }
        }
    }

    /** Filter 1：模拟 A8 Micrometer/MDC —— 进门塞 traceId 进 ThreadLocal，出门在 finally 必清理！ */
    static class TraceMdcFilter implements MiniFilter {
        @Override
        public void doFilter(MiniHttpRequest req, MiniHttpResponse resp, MiniFilterChain chain) throws Exception {
            String traceId = UUID.randomUUID().toString().substring(0, 8);
            TRACE_MDC.set(traceId);
            logLayer("4-Filter[MDC]", "注入 traceId 到当前线程 ThreadLocal，放行进入下一个 Filter");
            try {
                chain.doFilter(req, resp);
            } finally {
                logLayer("6-Filter[MDC-收尾]", "逆序退出洋葱，执行 TRACE_MDC.remove() 清理 ThreadLocal 防 Worker 线程串数据");
                TRACE_MDC.remove();
            }
        }
    }

    /** Filter 2：模拟 A1 Spring Security JwtAuthenticationFilter —— 验令牌，不通过直接 401 短路！ */
    static class SimpleAuthFilter implements MiniFilter {
        @Override
        public void doFilter(MiniHttpRequest req, MiniHttpResponse resp, MiniFilterChain chain) throws Exception {
            String token = req.headers().get("x-demo-token");
            if (!"secret-demo".equals(token)) {
                logLayer("4-Filter[Auth]", "缺少或非法 X-Demo-Token -> 直接短路返回 401（不会进入 DispatcherServlet 与 Controller！）");
                resp.setJson(401, "Unauthorized",
                        "{\"code\":\"UNAUTHORIZED\",\"message\":\"Filter层拦截：缺少有效 X-Demo-Token\",\"traceId\":\"" + TRACE_MDC.get() + "\"}");
                return;
            }
            logLayer("4-Filter[Auth]", "Token 验签通过 -> 写入安全上下文并放行");
            chain.doFilter(req, resp);
        }
    }

    // ==================== 第 5 层：业务 Service + JDK 动态代理 AOP + Controller ====================

    interface TagDemoService {
        String queryTopTags(int limit);
    }

    static class TagDemoServiceImpl implements TagDemoService {
        @Override
        public String queryTopTags(int limit) {
            logLayer("6-Service/DB", "执行核心业务逻辑（模拟向 HikariCP 借连接 -> 执行 1 条聚合 SQL 查询 " + limit + " 条标签）");
            return "{\"mode\":\"mini-optimized\",\"limit\":" + limit + ",\"sqlCount\":1,\"traceId\":\"" + TRACE_MDC.get() + "\"}";
        }
    }

    static class DemoTagController {
        private final TagDemoService tagService;

        DemoTagController(TagDemoService tagService) {
            this.tagService = tagService;
        }

        @MiniGetMapping("/api/demo/tags")
        public String getTags(int limit) {
            logLayer("5-Controller", "终于进入你的 Java 业务方法！入参 limit=" + limit);
            if (limit <= 0 || limit > 50) {
                throw new IllegalArgumentException("limit 必须在 1~50 之间，当前收到: " + limit);
            }
            // 打印当前真实的精简调用栈，直观验证：Worker线程 -> Filter洋葱 -> DispatcherServlet -> 反射 -> Controller
            StringBuilder stack = new StringBuilder();
            for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                if (frame.getClassName().startsWith("HttpRequestLifecycleLab")) {
                    String shortName = frame.getClassName().replace("HttpRequestLifecycleLab$", "");
                    stack.append("\n      <- ").append(shortName).append("#").append(frame.getMethodName())
                            .append(" (line ").append(frame.getLineNumber()).append(")");
                }
            }
            logLayer("5-Stack透视", "Controller 内部实时调用栈（自顶向下看谁调用了谁）：" + stack);
            return tagService.queryTopTags(limit);
        }
    }

    /** 第 5 层核心调度器：模拟 Spring MVC DispatcherServlet + HandlerMapping + AOP 代理 + 全局异常处理 */
    static class MiniDispatcherServlet {
        private final Map<String, Method> handlerMapping = new HashMap<>();
        private final DemoTagController controller;

        MiniDispatcherServlet() {
            // 用 JDK 动态代理包一层 Service，模拟 Spring AOP（@Transactional / 耗时监控切面）
            TagDemoService rawService = new TagDemoServiceImpl();
            TagDemoService aopProxy = (TagDemoService) Proxy.newProxyInstance(
                    TagDemoService.class.getClassLoader(),
                    new Class<?>[]{TagDemoService.class},
                    (proxy, method, args) -> {
                        long start = System.nanoTime();
                        logLayer("5-AOP代理[前置]", "JDK 动态代理拦截 " + method.getName() + "()：模拟开启只读事务 / 记录起始时间");
                        try {
                            Object result = method.invoke(rawService, args);
                            long costUs = (System.nanoTime() - start) / 1000;
                            logLayer("5-AOP代理[后置]", "代理收尾：提交事务并上报耗时 " + costUs + " us");
                            return result;
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    });
            this.controller = new DemoTagController(aopProxy);

            // 启动期扫描注解，构建路由表（URL -> Method）
            for (Method m : DemoTagController.class.getDeclaredMethods()) {
                MiniGetMapping mapping = m.getAnnotation(MiniGetMapping.class);
                if (mapping != null) {
                    handlerMapping.put(mapping.value(), m);
                }
            }
        }

        void doDispatch(MiniHttpRequest req, MiniHttpResponse resp) {
            logLayer("5-DispatcherServlet", "查 HandlerMapping 路由表，匹配路径: " + req.path());
            Method targetMethod = handlerMapping.get(req.path());
            if (targetMethod == null) {
                resp.setJson(404, "Not Found", "{\"code\":\"NOT_FOUND\",\"path\":\"" + req.path() + "\"}");
                return;
            }
            try {
                // 模拟 HandlerMethodArgumentResolver：把字符串 Query 参数解析转换为 int
                int limit = Integer.parseInt(req.queryParams().getOrDefault("limit", "10"));
                logLayer("5-ArgumentResolver", "将 Query 参数 ?limit=" + limit + " 绑定为方法入参 int limit，通过反射 invoke 调用 Controller");
                Object result = targetMethod.invoke(controller, limit);
                // 模拟 HttpMessageConverter 写回 JSON
                logLayer("6-MessageConverter", "Controller 返回业务对象 -> 序列化为 JSON，状态码 200");
                resp.setJson(200, "OK", String.valueOf(result));
            } catch (InvocationTargetException e) {
                // 模拟 @RestControllerAdvice 全局异常处理器
                Throwable root = e.getTargetException();
                if (root instanceof IllegalArgumentException) {
                    logLayer("6-ExceptionHandler", "捕获 Controller 抛出的参数异常 -> 统一翻译为 HTTP 400 JSON: " + root.getMessage());
                    resp.setJson(400, "Bad Request",
                            "{\"code\":\"INVALID_PARAM\",\"message\":\"" + root.getMessage() + "\",\"traceId\":\"" + TRACE_MDC.get() + "\"}");
                } else {
                    resp.setJson(500, "Internal Server Error", "{\"code\":\"INTERNAL_ERROR\"}");
                }
            } catch (Exception e) {
                resp.setJson(400, "Bad Request", "{\"code\":\"BAD_REQUEST\",\"message\":\"" + e.getMessage() + "\"}");
            }
        }
    }

    // ==================== 第 1~3 层：Mini-Tomcat（NIO Selector + Worker 线程池 + HTTP 报文解析） ====================

    static class MiniTomcatServer {
        private final int requestedPort;
        private volatile boolean running = true;
        private volatile int boundPort = -1;
        private final CountDownLatch readyLatch = new CountDownLatch(1);
        private Selector selector;
        private final AtomicInteger workerSeq = new AtomicInteger(1);
        private final ExecutorService workerPool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "mini-tomcat-worker-" + workerSeq.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        private final MiniDispatcherServlet dispatcher = new MiniDispatcherServlet();

        MiniTomcatServer(int requestedPort) {
            this.requestedPort = requestedPort;
        }

        int awaitBoundPort() throws InterruptedException {
            readyLatch.await();
            return boundPort;
        }

        void shutdown() {
            running = false;
            if (selector != null) {
                selector.wakeup();
            }
            workerPool.shutdownNow();
        }

        void startInCurrentThread() {
            try (ServerSocketChannel serverChannel = ServerSocketChannel.open();
                 Selector sel = Selector.open()) {
                this.selector = sel;
                serverChannel.configureBlocking(false);
                serverChannel.bind(new InetSocketAddress("127.0.0.1", requestedPort));
                serverChannel.register(sel, SelectionKey.OP_ACCEPT);
                this.boundPort = ((InetSocketAddress) serverChannel.getLocalAddress()).getPort();
                readyLatch.countDown();
                System.out.println("[1-OS/Selector] 启动底层多路复用器: " + sel.getClass().getSimpleName()
                        + " | 监听 127.0.0.1:" + boundPort);

                while (running) {
                    if (sel.select(200) == 0) {
                        continue;
                    }
                    Iterator<SelectionKey> it = sel.selectedKeys().iterator();
                    while (it.hasNext()) {
                        SelectionKey key = it.next();
                        it.remove();
                        if (!key.isValid()) {
                            continue;
                        }
                        if (key.isAcceptable()) {
                            // 模拟 Tomcat Acceptor：从 OS Accept 全连接队列领走一条新 TCP Socket
                            SocketChannel client = serverChannel.accept();
                            client.configureBlocking(false);
                            client.register(sel, SelectionKey.OP_READ);
                            logLayer("1-Acceptor/Poller", "收到新 TCP 连接 " + client.getRemoteAddress()
                                    + " -> 注册 OP_READ 交给 Selector 监听（IO 多路复用起作用处）");
                        } else if (key.isReadable()) {
                            SocketChannel client = (SocketChannel) key.channel();
                            ByteBuffer buf = ByteBuffer.allocate(4096);
                            int bytes = client.read(buf);
                            if (bytes <= 0) {
                                key.cancel();
                                client.close();
                                continue;
                            }
                            // 取消 OP_READ，把收到的原始字节交给 Tomcat Worker 线程跑业务（释放 Poller 继续盯其他连接！）
                            key.cancel();
                            buf.flip();
                            byte[] rawBytes = new byte[buf.remaining()];
                            buf.get(rawBytes);
                            logLayer("2-Poller->Worker", "IO 多路复用完成使命：从内核读出 " + bytes
                                    + " 字节原始数据，移交给 Worker 线程池处理！");
                            workerPool.submit(() -> handleInWorker(client, rawBytes));
                        }
                    }
                }
            } catch (IOException e) {
                if (running) {
                    e.printStackTrace();
                }
            }
        }

        private void handleInWorker(SocketChannel client, byte[] rawBytes) {
            try (SocketChannel ch = client) {
                // 第 3 层：HTTP 协议解析（把无边界字节流解析成 HttpServletRequest）
                MiniHttpRequest req = parseRawHttp(rawBytes);
                logLayer("3-HTTP解析[Coyote]", "原始字节流 -> 结构化 Request: " + req.method()
                        + " " + req.path() + " query=" + req.queryParams());

                MiniHttpResponse resp = new MiniHttpResponse();
                // 第 4~6 层：进入 Servlet Filter 洋葱链 -> DispatcherServlet -> AOP -> Controller
                MiniFilterChain chain = new MiniFilterChain(
                        List.of(new TraceMdcFilter(), new SimpleAuthFilter()),
                        dispatcher);
                chain.doFilter(req, resp);

                // 把响应拼回 HTTP 报文字节流写回内核 Socket 发送缓冲区
                byte[] bodyBytes = resp.body.getBytes(StandardCharsets.UTF_8);
                String httpResp = "HTTP/1.1 " + resp.status + " " + resp.statusText + "\r\n"
                        + "Content-Type: application/json; charset=UTF-8\r\n"
                        + "Content-Length: " + bodyBytes.length + "\r\n"
                        + "Connection: close\r\n\r\n" + resp.body;
                ch.write(ByteBuffer.wrap(httpResp.getBytes(StandardCharsets.UTF_8)));
                logLayer("6-Socket写回", "HTTP " + resp.status + " 响应字节流写入内核发送缓冲区，请求闭环完成！");
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        private MiniHttpRequest parseRawHttp(byte[] rawBytes) {
            String raw = new String(rawBytes, StandardCharsets.UTF_8);
            String[] lines = raw.split("\r\n");
            String[] reqLine = lines[0].split(" ");
            String method = reqLine[0];
            String rawUri = reqLine[1];
            String path = rawUri;
            Map<String, String> queryParams = new HashMap<>();
            int qIdx = rawUri.indexOf('?');
            if (qIdx >= 0) {
                path = rawUri.substring(0, qIdx);
                for (String pair : rawUri.substring(qIdx + 1).split("&")) {
                    String[] kv = pair.split("=", 2);
                    if (kv.length == 2) {
                        queryParams.put(kv[0], kv[1]);
                    }
                }
            }
            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < lines.length && !lines[i].isEmpty(); i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.put(lines[i].substring(0, colon).trim().toLowerCase(),
                            lines[i].substring(colon + 1).trim());
                }
            }
            return new MiniHttpRequest(method, path, queryParams, headers);
        }
    }

    private static void logLayer(String layer, String message) {
        String trace = TRACE_MDC.get();
        String traceTag = trace == null ? "-" : trace;
        System.out.printf("  [%s] [thread=%s | traceId=%s] %s%n",
                layer, Thread.currentThread().getName(), traceTag, message);
    }
}
