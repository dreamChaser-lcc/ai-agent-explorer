package com.aiexplorer.researchagent.infrastructure.cache.l1Tag;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

import com.aiexplorer.researchagent.infrastructure.lock.l1Tag.TagDistributedLock;

/**
 * 缓存三件套（雪崩 / 穿透 / 击穿）防护工具（L5）。
 *
 * <p>把课堂讲的三个经典缓存问题收口到一个直观的工具类里，方便阅读与单测验证：</p>
 * <ol>
 *   <li><b>防雪崩（TTL 随机抖动）</b>：{@link #computeJitterTtl(Duration, Duration)} 在基础过期时间上叠加随机秒数；</li>
 *   <li><b>防击穿（分布式互斥锁 + 双重检查重建）</b>：{@link #getOrLoadWithMutex} 结合 L4 的
 *       {@link TagDistributedLock}，在多实例集群下保证同一热点 key 过期时全集群只回源一次数据库；</li>
 *   <li><b>防穿透（空值占位）</b>：回源返回 {@code null} 时依然写入缓存（Spring Cache 内部包装为
 *       {@code NullValue}），拦截针对不存在 key 的高频重复查询。</li>
 * </ol>
 */
@Component
public class TagCacheGuard {

    private final CacheManager cacheManager;
    private final TagDistributedLock distributedLock;

    public TagCacheGuard(CacheManager cacheManager, TagDistributedLock distributedLock) {
        this.cacheManager = cacheManager;
        this.distributedLock = distributedLock;
    }

    /**
     * 计算带随机抖动的过期时间（防缓存雪崩）。
     *
     * <p>原理：如果 1000 个缓存 key 同时设置了固定 10 分钟 TTL，10 分钟后它们会在同一秒集体过期，
     * 瞬间流量全部打到数据库。给每个 key 叠加一个 {@code [0, maxJitter]} 的随机时间，
     * 就能把失效高峰平摊到一段窗口内。</p>
     *
     * @param baseTtl   基础过期时间（如 10 分钟）
     * @param maxJitter 最大随机抖动幅度（如 120 秒）
     * @return 落在 {@code [baseTtl, baseTtl + maxJitter]} 区间的最终 TTL
     */
    public static Duration computeJitterTtl(Duration baseTtl, Duration maxJitter) {
        if (maxJitter == null || maxJitter.isZero() || maxJitter.isNegative()) {
            return baseTtl;
        }
        long jitterMillis = ThreadLocalRandom.current().nextLong(maxJitter.toMillis() + 1);
        return baseTtl.plusMillis(jitterMillis);
    }

    /**
     * 双重检查 + 分布式互斥锁缓存加载（防缓存击穿 + 空值缓存防穿透）。
     *
     * <p>与 {@code @Cacheable(sync = true)} 的对比：{@code sync = true} 只在单 JVM 内互斥；
     * 本方法复用 L4 的 {@link TagDistributedLock}，在多实例集群下也能保证只有一个节点回源查库。</p>
     *
     * @param cacheName 缓存空间名（如 {@link TagCacheConfiguration#CACHE_TAG_BY_ID}）
     * @param key       缓存 key
     * @param type      期望返回类型
     * @param loader    缓存未命中时的回源加载函数（例如查数据库）
     * @return 缓存值或回源加载结果（允许返回 {@code null}，空值也会被缓存以防穿透）
     */
    public <T> T getOrLoadWithMutex(String cacheName, Object key, Class<T> type, Supplier<T> loader) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache == null) {
            return loader.get();
        }

        // 第 1 步（第一次查缓存）：绝大多数请求直接命中返回，不碰锁也不碰数据库
        Cache.ValueWrapper firstHit = cache.get(key);
        if (firstHit != null) {
            return cast(firstHit.get(), type);
        }

        // 第 2 步（缓存未命中 → 抢分布式互斥锁）：只允许一个线程回源重建缓存
        String lockKey = "cache:" + cacheName + ":" + key;
        String token = distributedLock.tryLock(lockKey, Duration.ofSeconds(5));
        if (token == null) {
            // 未抢到锁：说明别的线程正在回源重建，短暂等待后再读一次缓存（兜底再回源）
            sleepQuietly(30);
            Cache.ValueWrapper retryHit = cache.get(key);
            return retryHit != null ? cast(retryHit.get(), type) : loader.get();
        }

        try {
            // 第 3 步（双重检查 Double-Check）：拿到锁后再查一次缓存，防止前一个持锁线程刚写完缓存
            Cache.ValueWrapper secondHit = cache.get(key);
            if (secondHit != null) {
                return cast(secondHit.get(), type);
            }

            // 第 4 步（真正回源查库并回填缓存）：即使 loader 返回 null，cache.put(key, null) 也会写入空值占位防穿透
            T loaded = loader.get();
            cache.put(key, loaded);
            return loaded;
        } finally {
            // 第 5 步：无论成功或异常，务必在 finally 中释放分布式锁
            distributedLock.unlock(lockKey, token);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T cast(Object value, Class<T> type) {
        return value == null ? null : (T) value;
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
