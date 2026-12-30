import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A8 零外部依赖高并发 HTTP 压测器（基于 Java 21 原生 HttpClient Keep-Alive 连接池）。
 *
 * <p><b>为什么不用 PowerShell Start-Job 做压测？</b>
 * PowerShell Start-Job 每次并发都要拉起独立 OS 进程，客户端自身开销就把真实 QPS 压低了 10 倍以上；
 * 本工具使用单一 JVM + 固定线程池 + HTTP/1.1 长连接池，可在本地 Windows 上轻松打满数千 QPS，
 * 准确测出服务端优化前后的真实 QPS 与 P50/P95/P99 分位延迟。</p>
 *
 * <p><b>运行示例（在 example-java 目录下）</b>：</p>
 * <pre>
 * javac -encoding UTF-8 HttpLoadBenchLab.java
 * java "-Dstdout.encoding=UTF-8" HttpLoadBenchLab "http://127.0.0.1:8080/api/v1/observability/bench/naive?limit=20" 200 20 10
 * java "-Dstdout.encoding=UTF-8" HttpLoadBenchLab "http://127.0.0.1:8080/api/v1/observability/bench/optimized?limit=20" 400 20 20
 * </pre>
 */
public class HttpLoadBenchLab {

    private static final Pattern DB_QUERY_PATTERN = Pattern.compile("\"dbQueryCount\"\\s*:\\s*(\\d+)");
    private static final Pattern CACHE_HIT_PATTERN = Pattern.compile("\"cacheHit\"\\s*:\\s*(true|false)");

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.out.println("用法: java HttpLoadBenchLab <URL> <总请求数> <并发线程数> [预热请求数]");
            System.out.println("示例: java HttpLoadBenchLab http://127.0.0.1:8080/api/v1/observability/bench/naive?limit=20 200 20 10");
            return;
        }

        String url = args[0];
        int totalRequests = Integer.parseInt(args[1]);
        int concurrency = Integer.parseInt(args[2]);
        int warmupRequests = args.length >= 4 ? Integer.parseInt(args[3]) : Math.min(20, totalRequests / 5);

        // 显式关闭本机代理（NO_PROXY），防止 JAVA_TOOL_OPTIONS 中的 127.0.0.1:7897 代理污染本地压测延迟
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .proxy(HttpClient.Builder.NO_PROXY)
                .build();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build();

        System.out.println("============================================================");
        System.out.printf("[A8-Bench] 目标 URL : %s%n", url);
        System.out.printf("[A8-Bench] 压测参数 : total=%d | concurrency=%d | warmup=%d%n",
                totalRequests, concurrency, warmupRequests);

        // 第 1 步：JIT 与连接池预热（不计入正式报告，消除冷启动毛刺）
        for (int i = 0; i < warmupRequests; i++) {
            client.send(request, HttpResponse.BodyHandlers.discarding());
        }

        // 第 2 步：正式多线程并发压测
        long[] latenciesUs = new long[totalRequests];
        AtomicInteger cursor = new AtomicInteger(0);
        Map<Integer, AtomicInteger> statusDist = new ConcurrentHashMap<>();
        AtomicLong totalDbQueries = new AtomicLong(0);
        AtomicInteger cacheHitCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);

        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(concurrency);

        for (int w = 0; w < concurrency; w++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    startGate.await();
                    while (true) {
                        int idx = cursor.getAndIncrement();
                        if (idx >= totalRequests) {
                            break;
                        }
                        long t0 = System.nanoTime();
                        try {
                            HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString());
                            long costUs = (System.nanoTime() - t0) / 1_000L;
                            latenciesUs[idx] = costUs;
                            statusDist.computeIfAbsent(resp.statusCode(), k -> new AtomicInteger()).incrementAndGet();
                            if (resp.statusCode() >= 400) {
                                errorCount.incrementAndGet();
                            }
                            // 如果响应是 A8 对比 JSON，顺带统计真实 SQL 往返总数与缓存命中数
                            String body = resp.body();
                            if (body != null && !body.isEmpty()) {
                                Matcher dbMatcher = DB_QUERY_PATTERN.matcher(body);
                                if (dbMatcher.find()) {
                                    totalDbQueries.addAndGet(Long.parseLong(dbMatcher.group(1)));
                                }
                                Matcher cacheMatcher = CACHE_HIT_PATTERN.matcher(body);
                                if (cacheMatcher.find() && "true".equals(cacheMatcher.group(1))) {
                                    cacheHitCount.incrementAndGet();
                                }
                            }
                        } catch (Exception ex) {
                            latenciesUs[idx] = (System.nanoTime() - t0) / 1_000L;
                            statusDist.computeIfAbsent(599, k -> new AtomicInteger()).incrementAndGet();
                            errorCount.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await();
        long benchStartNs = System.nanoTime();
        startGate.countDown();
        done.await();
        long benchElapsedNs = System.nanoTime() - benchStartNs;
        pool.shutdown();

        // 第 3 步：精确计算 QPS 与 P50 / P90 / P95 / P99 / Max 分位延迟
        Arrays.sort(latenciesUs);
        double elapsedSec = Math.max(benchElapsedNs / 1_000_000_000.0, 0.0001);
        double qps = totalRequests / elapsedSec;
        long sumUs = 0;
        for (long v : latenciesUs) {
            sumUs += v;
        }
        double avgMs = (sumUs / (double) totalRequests) / 1000.0;
        double p50Ms = percentile(latenciesUs, 0.50) / 1000.0;
        double p90Ms = percentile(latenciesUs, 0.90) / 1000.0;
        double p95Ms = percentile(latenciesUs, 0.95) / 1000.0;
        double p99Ms = percentile(latenciesUs, 0.99) / 1000.0;
        double maxMs = latenciesUs[totalRequests - 1] / 1000.0;

        System.out.println("---------------------- 压测统计报告 ------------------------");
        System.out.printf("总耗时     : %.3f s%n", elapsedSec);
        System.out.printf("真实吞吐   : %.1f req/s (QPS)%n", qps);
        System.out.printf("成功率     : %.2f%% (失败=%d)%n",
                ((totalRequests - errorCount.get()) * 100.0) / totalRequests, errorCount.get());
        System.out.printf("延迟分布   : Avg=%.2fms | P50=%.2fms | P90=%.2fms | P95=%.2fms | P99=%.2fms | Max=%.2fms%n",
                avgMs, p50Ms, p90Ms, p95Ms, p99Ms, maxMs);
        System.out.printf("状态码分布 : %s%n", statusDist);
        System.out.printf("业务内省   : 累计 SQL 往返=%d 次 (均 %.2f 次/请求) | 缓存命中=%d/%d (%.1f%%)%n",
                totalDbQueries.get(),
                totalDbQueries.get() / (double) totalRequests,
                cacheHitCount.get(),
                totalRequests,
                (cacheHitCount.get() * 100.0) / totalRequests);
        System.out.println("============================================================");
    }

    private static long percentile(long[] sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        idx = Math.max(0, Math.min(idx, sorted.length - 1));
        return sorted[idx];
    }
}
