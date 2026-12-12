package com.aiexplorer.researchagent.application.service.l1Tag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.UpdateTagRequestDto;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.cache.l1Tag.TagCacheConfiguration;
import com.aiexplorer.researchagent.infrastructure.cache.l1Tag.TagCacheGuard;
import com.aiexplorer.researchagent.shared.exception.TagNotFoundException;

/**
 * L5 缓存集成测试（覆盖验收标准 A1–A5：命中 / 失效 / 防穿透 / 防击穿 / 防雪崩）。
 *
 * <p>使用 {@code @ActiveProfiles("lite")} + 内存 H2 + {@code ConcurrentMapCacheManager}，
 * 零外部依赖即可验证 Spring Cache AOP 代理与 {@link TagCacheGuard} 的真实行为。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:l5test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("lite")
class L5CacheTest {

    @Autowired
    private TagService tagService;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private TagCacheGuard tagCacheGuard;

    /** 用 Spy 包装真实 TagRepository：既走真实 SQL，又能精确断言查库次数。 */
    @MockitoSpyBean
    private TagRepository tagRepository;

    @BeforeEach
    void clearCachesAndSpy() {
        clearCache(TagCacheConfiguration.CACHE_TAG_BY_ID);
        clearCache(TagCacheConfiguration.CACHE_TAG_BY_NAME);
        clearInvocations(tagRepository);
    }

    /** A1：缓存命中 —— 连续两次 getTagById 只查库 1 次。 */
    @Test
    void a1GetTagByIdShouldHitCacheOnSecondCall() {
        TagVo created = createTag("缓存命中-" + shortId());
        UUID id = UUID.fromString(created.id());
        clearInvocations(tagRepository);

        TagVo first = tagService.getTagById(id);
        TagVo second = tagService.getTagById(id);

        assertThat(second).isEqualTo(first);
        // 核心断言：第 2 次直接命中 @Cacheable 缓存，Repository.findById 只被调用 1 次
        verify(tagRepository, times(1)).findById(id);
    }

    /** A2：Cache-Aside 失效 —— updateTag / deleteTag 后旧缓存被清除，不读脏数据。 */
    @Test
    void a2UpdateAndDeleteShouldEvictCache() {
        TagVo created = createTag("缓存失效-" + shortId());
        UUID id = UUID.fromString(created.id());

        // 先预热缓存
        assertThat(tagService.getTagById(id).description()).isEqualTo("初始描述");
        clearInvocations(tagRepository);

        // 1. 更新标签 → 触发 @CacheEvict
        UpdateTagRequestDto updateDto = new UpdateTagRequestDto();
        updateDto.setDescription("更新后描述");
        updateDto.setVersion(0);
        tagService.updateTag(id, updateDto);

        // 更新后再查必须回源拿到最新描述（不再命中旧缓存）
        TagVo afterUpdate = tagService.getTagById(id);
        assertThat(afterUpdate.description()).isEqualTo("更新后描述");
        assertThat(afterUpdate.version()).isEqualTo(1);

        // 2. 删除标签 → 触发 @CacheEvict，再查必须抛 404（无脏缓存残留）
        tagService.deleteTag(id);
        assertThrows(TagNotFoundException.class, () -> tagService.getTagById(id));
    }

    /** A3：防缓存穿透 —— 空值也会被缓存；创建同名标签后自动清掉空值占位。 */
    @Test
    void a3NullValueCacheShouldPreventPenetrationAndEvictOnCreate() {
        String missingName = "不存在标签-" + shortId();
        clearInvocations(tagRepository);

        // 第 1 次查不存在的标签名 → 回源 DB 返回 null 并写入空值占位
        assertThat(tagService.getTagByName(missingName)).isNull();
        // 第 2 次查同一个不存在的标签名 → 直接命中空值缓存，不打数据库
        assertThat(tagService.getTagByName(missingName)).isNull();
        verify(tagRepository, times(1)).findByName(missingName);

        // 创建同名标签 → createTag 上的 @CacheEvict 清掉空值占位
        TagVo created = createTag(missingName);
        TagVo reloaded = tagService.getTagByName(missingName);
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.id()).isEqualTo(created.id());
    }

    /** A4：防缓存击穿 —— 10 线程并发查同一冷缓存 key，@Cacheable(sync=true) 保证只回源 1 次。 */
    @Test
    void a4ConcurrentReadColdKeyShouldOnlyHitDatabaseOnce() throws Exception {
        TagVo created = createTag("防击穿-" + shortId());
        UUID id = UUID.fromString(created.id());
        clearCache(TagCacheConfiguration.CACHE_TAG_BY_ID);
        clearInvocations(tagRepository);

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<TagVo>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return tagService.getTagById(id);
                }));
            }
            ready.await();
            start.countDown();
            for (Future<TagVo> future : futures) {
                assertThat(future.get().id()).isEqualTo(created.id());
            }
        } finally {
            pool.shutdownNow();
        }

        // 10 个并发线程同时未命中缓存，sync = true 保证只打库 1 次
        verify(tagRepository, times(1)).findById(id);

        // 顺带验证 TagCacheGuard.getOrLoadWithMutex 双重检查重建只调用 1 次 loader
        AtomicInteger loadCount = new AtomicInteger(0);
        String guardKey = "guard-" + shortId();
        String v1 = tagCacheGuard.getOrLoadWithMutex(
                TagCacheConfiguration.CACHE_TAG_BY_ID, guardKey, String.class, () -> {
                    loadCount.incrementAndGet();
                    return "loaded-value";
                });
        String v2 = tagCacheGuard.getOrLoadWithMutex(
                TagCacheConfiguration.CACHE_TAG_BY_ID, guardKey, String.class, () -> {
                    loadCount.incrementAndGet();
                    return "should-not-run";
                });
        assertThat(v1).isEqualTo("loaded-value");
        assertThat(v2).isEqualTo("loaded-value");
        assertThat(loadCount.get()).isEqualTo(1);
    }

    /** A5：防缓存雪崩 —— TTL 随机抖动落在 [base, base + maxJitter] 区间且具有离散度。 */
    @Test
    void a5JitterTtlShouldSpreadExpirationWindow() {
        Duration base = Duration.ofMinutes(10);
        Duration maxJitter = Duration.ofSeconds(120);
        Set<Long> samples = new HashSet<>();

        for (int i = 0; i < 30; i++) {
            Duration ttl = TagCacheGuard.computeJitterTtl(base, maxJitter);
            assertThat(ttl).isGreaterThanOrEqualTo(base);
            assertThat(ttl).isLessThanOrEqualTo(base.plus(maxJitter));
            samples.add(ttl.toMillis());
        }
        // 30 次采样应产生多个不同 TTL，避免所有 key 在同一毫秒集体过期
        assertThat(samples.size()).isGreaterThan(1);
    }

    private TagVo createTag(String name) {
        CreateTagRequestDto dto = new CreateTagRequestDto();
        dto.setName(name);
        dto.setDescription("初始描述");
        return tagService.createTag(dto);
    }

    private void clearCache(String cacheName) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.clear();
        }
    }

    private String shortId() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
