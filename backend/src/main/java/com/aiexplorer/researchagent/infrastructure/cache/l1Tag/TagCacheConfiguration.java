package com.aiexplorer.researchagent.infrastructure.cache.l1Tag;

import java.time.Duration;

import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.support.NullValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 标签域缓存配置（L5：缓存名常量 + Redis 独立序列化与抖动 TTL 定制）。
 *
 * <p><b>为什么需要单独定制（不复用全局 CacheConfiguration）</b>：</p>
 * <ul>
 *   <li>项目全局的 {@code CacheConfiguration} 把默认序列化类型绑定为了 {@code ResearchReportResponse.class}；</li>
 *   <li>标签域缓存的是 {@link TagVo}，若共用默认配置会在 Redis 反序列化时直接报类型不匹配；</li>
 *   <li>通过 {@link RedisCacheManagerBuilderCustomizer} 只针对 {@code l1TagById} / {@code l1TagByName}
 *       定制独立序列化器与 TTL，完全不破坏原有报告缓存。</li>
 * </ul>
 *
 * <p><b>双环境兼容</b>：</p>
 * <ul>
 *   <li>{@code lite} 环境（{@code app.cache.enabled=false}，{@code spring.cache.type=simple}）：
 *       本类的 Redis Bean 不加载，Spring Boot 自动使用内存 {@code ConcurrentMapCacheManager}；</li>
 *   <li>{@code redis} 环境（{@code app.cache.enabled=true}）：
 *       本类生效，使用 Jackson JSON 序列化存入 Redis，并设置基础 TTL + 随机抖动防雪崩。</li>
 * </ul>
 */
@Configuration
public class TagCacheConfiguration {

    /** 按主键 id 查询标签详情的缓存命名空间（Redis 中 key 形如 l1TagById::<uuid>）。 */
    public static final String CACHE_TAG_BY_ID = "l1TagById";

    /** 按名称精确查询标签的缓存命名空间（允许缓存 null 占位，防止缓存穿透）。 */
    public static final String CACHE_TAG_BY_NAME = "l1TagByName";

    /** 标签缓存基础过期时间（10 分钟）。 */
    public static final Duration BASE_TTL = Duration.ofMinutes(10);

    /** 防雪崩最大随机抖动（120 秒）：实际 TTL 落在 [10m, 12m]，打散同时过期的风险。 */
    public static final Duration MAX_TTL_JITTER = Duration.ofSeconds(120);

    /** 空值占位短 TTL（1 分钟）：防缓存穿透的同时尽量少占 Redis 内存，且减少误建后的短暂不一致窗口。 */
    public static final Duration NULL_VALUE_TTL = Duration.ofMinutes(1);

    /**
     * 仅在启用 Redis 缓存时注册：为标签域的两个缓存空间定制 JSON 序列化器与逐 Key 动态 TTL。
     */
    @Bean
    @ConditionalOnProperty(prefix = "app.cache", name = "enabled", havingValue = "true", matchIfMissing = true)
    public RedisCacheManagerBuilderCustomizer tagRedisCacheManagerBuilderCustomizer() {
        // 第 1 步：构造支持 Java 8 时间类型的 ObjectMapper
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        // 第 2 步：为 TagVo 定制 JSON 序列化器（比 JDK 二进制序列化可读性更好、跨版本更稳）
        Jackson2JsonRedisSerializer<TagVo> tagVoSerializer = new Jackson2JsonRedisSerializer<>(mapper, TagVo.class);

        // 第 3 步：分别为两个缓存空间配置动态 TtlFunction（★ 必须拆开，避开 sync=true 传 value=null 的坑）：
        // 实测（spring-data-redis 3.5.10）：
        //   · @Cacheable(sync = true) 走 RedisCache.get(key, Callable valueLoader)，
        //     在【还没查库拿到 value 之前】就调了 getTimeToLive(key) → 硬编码传 value = null！
        //   · 如果共用 "value == null → 60s"，所有正常 TagVo 都会被误设成 60s 并迅速过期。
        //
        // ① l1TagById（getTagById 开启了 sync=true，且查不到抛 404 不存空值）→ 始终返回 [10m, 12m] 抖动 TTL；
        RedisCacheConfiguration tagByIdCacheConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl((key, value) -> TagCacheGuard.computeJitterTtl(BASE_TTL, MAX_TTL_JITTER))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(tagVoSerializer));

        // ② l1TagByName（getTagByName 去掉了 sync=true，走 put(key, value) 能拿到真实 value）：
        //    - 空值占位（null / NullValue）→ 1 分钟短 TTL（防穿透且不长期占内存）；
        //    - 正常 TagVo                  → [10m, 12m] 随机抖动 TTL（打散过期时间防雪崩）。
        RedisCacheConfiguration tagByNameCacheConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl((key, value) -> {
                    if (value == null || value instanceof NullValue) {
                        return NULL_VALUE_TTL;
                    }
                    return TagCacheGuard.computeJitterTtl(BASE_TTL, MAX_TTL_JITTER);
                })
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(tagVoSerializer));

        // 第 4 步：只绑定到标签域的两个缓存空间，不影响全局其他缓存
        return builder -> builder
                .withCacheConfiguration(CACHE_TAG_BY_ID, tagByIdCacheConfig)
                .withCacheConfiguration(CACHE_TAG_BY_NAME, tagByNameCacheConfig);
    }
}
