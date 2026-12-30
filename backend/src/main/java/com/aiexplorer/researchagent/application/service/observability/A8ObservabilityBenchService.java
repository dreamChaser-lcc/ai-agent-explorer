package com.aiexplorer.researchagent.application.service.observability;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import com.aiexplorer.researchagent.api.vo.observability.A8BenchSummaryVo;
import com.aiexplorer.researchagent.api.vo.observability.TagSummaryStatVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagSummaryPo;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag.TagMapper;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag.TaskTagMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * A8 可观测全栈与性能压测对比核心服务。
 *
 * <p><b>核心对比场景（同一业务语义：查询前 N 个标签及其各自关联的研究任务数）</b>：</p>
 * <ol>
 *   <li>{@link #queryTagSummaryNaive(int)}（优化前反面教材）：
 *       先查全量标签列表，再在 Java 循环里逐条回表查标签详情 + 逐条查关联任务数，产生经典的
 *       <b>1 + 2N 次串行数据库往返（N+1 查询灾难）</b>，且无任何缓存保护；</li>
 *   <li>{@link #queryTagSummaryOptimized(int)}（优化后生产级方案）：
 *       ① 先读缓存（{@code dev-docker} 下读真实 Redis，无 Redis 时自动降级本地 Caffeine，TTL 30 秒）；
 *       ② 缓存未命中时通过按键细粒度双检锁防缓存击穿，仅执行 <b>1 条 {@code LEFT JOIN + GROUP BY} 批量聚合 SQL</b>
 *       一次性拉出全部统计结果并回填缓存。</li>
 * </ol>
 *
 * <p><b>可观测三支柱埋点</b>：</p>
 * <ul>
 *   <li><b>Metrics</b>：{@code a8.bench.duration}（带 Prometheus 直方图桶，支持 PromQL 算 P95/P99）、
 *       {@code a8.bench.db.queries.total}（真实累计数据库 SQL 往返次数）、
 *       {@code a8.bench.cache.requests.total}（统计缓存命中率）；</li>
 *   <li><b>Traces</b>：使用 Spring Boot 3 原生 {@link ObservationRegistry} 对每个 DB/缓存子步骤打独立 Span，
 *       可在 Zipkin 瀑布图中直观看到 N+1 阶梯瀑布 vs 优化后极简 2-Span；</li>
 *   <li><b>Logs</b>：所有日志自动通过 MDC 附带 {@code [服务名,traceId,spanId]}。</li>
 * </ul>
 */
@Slf4j
@Service
public class A8ObservabilityBenchService {

    public static final String METRIC_BENCH_DURATION = "a8.bench.duration";
    public static final String METRIC_BENCH_DB_QUERIES = "a8.bench.db.queries.total";
    public static final String METRIC_BENCH_CACHE_REQUESTS = "a8.bench.cache.requests.total";

    private static final String REDIS_CACHE_KEY_PREFIX = "a8:bench:tag-summary:";
    private static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private final TagMapper tagMapper;
    private final TaskTagMapper taskTagMapper;
    private final MeterRegistry meterRegistry;
    private final ObservationRegistry observationRegistry;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final boolean redisCacheEnabled;

    /** 无 Redis（如 lite/单测）时的本地降级短效缓存，TTL 与 Redis 一致为 30 秒。 */
    private final Cache<Integer, List<TagSummaryStatVo>> localFallbackCache = Caffeine.newBuilder()
            .expireAfterWrite(CACHE_TTL)
            .maximumSize(64)
            .build();

    /** 按 limit 分段的轻量互斥锁，防止缓存失效瞬间高并发请求同时击穿数据库。 */
    private final ConcurrentHashMap<Integer, Object> rebuildLocks = new ConcurrentHashMap<>();

    public A8ObservabilityBenchService(
            TagMapper tagMapper,
            TaskTagMapper taskTagMapper,
            MeterRegistry meterRegistry,
            ObservationRegistry observationRegistry,
            ObjectMapper objectMapper,
            @Autowired(required = false) StringRedisTemplate stringRedisTemplate,
            @Value("${app.cache.enabled:false}") boolean redisCacheEnabled) {
        this.tagMapper = tagMapper;
        this.taskTagMapper = taskTagMapper;
        this.meterRegistry = meterRegistry;
        this.observationRegistry = observationRegistry;
        this.objectMapper = objectMapper;
        this.stringRedisTemplate = stringRedisTemplate;
        this.redisCacheEnabled = redisCacheEnabled;
    }

    /**
     * 优化前反面教材：无缓存 + 典型 N+1 循环查库（每次请求触发 {@code 1 + 2N} 次 SQL 往返）。
     */
    public A8BenchSummaryVo queryTagSummaryNaive(int rawLimit) {
        int limit = clampLimit(rawLimit);
        long startNanos = System.nanoTime();
        int dbQueries = 0;

        // 第 1 次 SQL：查全量标签并在内存中截断前 limit 条
        List<TagEntity> allTags = Observation.createNotStarted("a8.db.list-tags", observationRegistry)
                .lowCardinalityKeyValue("mode", "naive")
                .observe(tagMapper::selectAll);
        dbQueries++;

        List<TagEntity> targetTags = allTags.size() > limit ? allTags.subList(0, limit) : allTags;
        List<TagSummaryStatVo> items = new ArrayList<>(targetTags.size());

        // 典型 N+1 灾难：循环内逐条回表查详情 + 逐条查关联任务计数（产生 2N 次串行 DB 往返！）
        for (TagEntity tag : targetTags) {
            TagEntity detail = Observation.createNotStarted("a8.db.select-tag-detail", observationRegistry)
                    .lowCardinalityKeyValue("mode", "naive")
                    .observe(() -> tagMapper.selectById(tag.getId()));
            dbQueries++;

            long taskCount = Observation.createNotStarted("a8.db.count-tasks", observationRegistry)
                    .lowCardinalityKeyValue("mode", "naive")
                    .observe(() -> taskTagMapper.countTasksByTagId(tag.getId()));
            dbQueries++;

            TagEntity resolved = detail != null ? detail : tag;
            items.add(new TagSummaryStatVo(
                    resolved.getId(),
                    resolved.getName(),
                    resolved.getStatus(),
                    taskCount));
        }

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        recordMetrics("naive", false, dbQueries, elapsedMs);
        log.debug("[A8-Bench] mode=naive limit={} items={} dbQueries={} elapsedMs={}",
                limit, items.size(), dbQueries, elapsedMs);
        return new A8BenchSummaryVo("naive", false, dbQueries, elapsedMs, items.size(), items);
    }

    /**
     * 优化后生产级方案：缓存优先 + 单飞防击穿 + 单条 {@code LEFT JOIN GROUP BY} 批量聚合 SQL（0 或 1 次 SQL）。
     */
    public A8BenchSummaryVo queryTagSummaryOptimized(int rawLimit) {
        int limit = clampLimit(rawLimit);
        long startNanos = System.nanoTime();

        // 第 1 步：优先查缓存（Redis 或降级本地 Caffeine）
        List<TagSummaryStatVo> cached = readCache(limit);
        if (cached != null) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            recordMetrics("optimized", true, 0, elapsedMs);
            return new A8BenchSummaryVo("optimized", true, 0, elapsedMs, cached.size(), cached);
        }

        // 第 2 步：缓存未命中时按键加轻量互斥锁 + 二次检查，避免高并发冷穿透把 DB 打挂
        Object lock = rebuildLocks.computeIfAbsent(limit, k -> new Object());
        List<TagSummaryStatVo> items;
        int dbQueries = 0;
        boolean cacheHit = false;
        synchronized (lock) {
            List<TagSummaryStatVo> doubleChecked = readCache(limit);
            if (doubleChecked != null) {
                items = doubleChecked;
                cacheHit = true;
            } else {
                // 仅执行 1 条批量聚合 SQL，彻底消除 N+1 往返
                List<TagSummaryPo> batch = Observation.createNotStarted("a8.db.batch-summary", observationRegistry)
                        .lowCardinalityKeyValue("mode", "optimized")
                        .observe(() -> taskTagMapper.selectTagSummaryBatch(limit));
                dbQueries = 1;
                items = batch.stream()
                        .map(po -> new TagSummaryStatVo(
                                po.getTagId(),
                                po.getTagName(),
                                po.getStatus(),
                                po.getTaskCount()))
                        .toList();
                writeCache(limit, items);
            }
        }

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        recordMetrics("optimized", cacheHit, dbQueries, elapsedMs);
        log.debug("[A8-Bench] mode=optimized limit={} cacheHit={} items={} dbQueries={} elapsedMs={}",
                limit, cacheHit, items.size(), dbQueries, elapsedMs);
        return new A8BenchSummaryVo("optimized", cacheHit, dbQueries, elapsedMs, items.size(), items);
    }

    /**
     * 手动清理指定 limit 的优化缓存（用于压测前模拟冷启动或验证缓存穿透重建）。
     */
    public void evictOptimizedCache(int rawLimit) {
        int limit = clampLimit(rawLimit);
        localFallbackCache.invalidate(limit);
        if (useRealRedis()) {
            stringRedisTemplate.delete(redisCacheKey(limit));
        }
        log.info("[A8-Bench] 已清理优化路径缓存 limit={} useRedis={}", limit, useRealRedis());
    }

    private List<TagSummaryStatVo> readCache(int limit) {
        return Observation.createNotStarted("a8.cache.get", observationRegistry)
                .lowCardinalityKeyValue("store", useRealRedis() ? "redis" : "caffeine")
                .observe(() -> {
                    if (useRealRedis()) {
                        String rawJson = stringRedisTemplate.opsForValue().get(redisCacheKey(limit));
                        if (rawJson == null || rawJson.isBlank()) {
                            return null;
                        }
                        try {
                            return objectMapper.readValue(rawJson, new TypeReference<List<TagSummaryStatVo>>() {
                            });
                        } catch (Exception ex) {
                            log.warn("[A8-Bench] 反序列化 Redis 缓存失败，将回源重建 key={}", redisCacheKey(limit), ex);
                            return null;
                        }
                    }
                    return localFallbackCache.getIfPresent(limit);
                });
    }

    private void writeCache(int limit, List<TagSummaryStatVo> items) {
        Observation.createNotStarted("a8.cache.put", observationRegistry)
                .lowCardinalityKeyValue("store", useRealRedis() ? "redis" : "caffeine")
                .observe(() -> {
                    if (useRealRedis()) {
                        try {
                            String json = objectMapper.writeValueAsString(items);
                            stringRedisTemplate.opsForValue().set(redisCacheKey(limit), json, CACHE_TTL);
                        } catch (Exception ex) {
                            log.warn("[A8-Bench] 写入 Redis 缓存失败 key={}", redisCacheKey(limit), ex);
                        }
                    } else {
                        localFallbackCache.put(limit, items);
                    }
                });
    }

    private void recordMetrics(String mode, boolean cacheHit, int dbQueries, long elapsedMs) {
        Timer.builder(METRIC_BENCH_DURATION)
                .description("A8 压测前后对比接口业务耗时分布")
                .tag("mode", mode)
                .publishPercentileHistogram()
                .register(meterRegistry)
                .record(elapsedMs, TimeUnit.MILLISECONDS);

        if (dbQueries > 0) {
            Counter.builder(METRIC_BENCH_DB_QUERIES)
                    .description("A8 压测对比接口累计执行的数据库 SQL 往返次数")
                    .tag("mode", mode)
                    .register(meterRegistry)
                    .increment(dbQueries);
        }

        if ("optimized".equals(mode)) {
            Counter.builder(METRIC_BENCH_CACHE_REQUESTS)
                    .description("A8 优化路径缓存命中与未命中计数")
                    .tag("result", cacheHit ? "hit" : "miss")
                    .register(meterRegistry)
                    .increment();
        }
    }

    private boolean useRealRedis() {
        return redisCacheEnabled && stringRedisTemplate != null;
    }

    private static String redisCacheKey(int limit) {
        return REDIS_CACHE_KEY_PREFIX + limit;
    }

    private static int clampLimit(int rawLimit) {
        if (rawLimit < 1) {
            return 1;
        }
        return Math.min(rawLimit, 50);
    }
}
