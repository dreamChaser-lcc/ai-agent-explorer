package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 幂等存储自动装配配置类（L4）。
 *
 * <p>通过 {@code app.idempotency.mode} 切换幂等存储实现：</p>
 * <ul>
 *   <li>{@code redisson}（且存在 {@link RedissonClient}）→ {@link RedissonIdempotencyStore}</li>
 *   <li>{@code redis}（且存在 {@link StringRedisTemplate}）→ {@link RedisIdempotencyStore}</li>
 *   <li>默认/未配置/无 Redis 环境（{@code @ConditionalOnMissingBean} 兜底）→ {@link DatabaseIdempotencyStore}</li>
 * </ul>
 */
@Configuration
public class IdempotencyStoreConfiguration {

    /**
     * ① 方案三（Redisson 版）：需同时满足两个条件才会注册：
     * <ul>
     *   <li>配置文件设置了 {@code app.idempotency.mode=redisson}；</li>
     *   <li>Spring 容器中已创建 {@link RedissonClient}（即未排除 Redisson 自动装配且配置了 Redis）。</li>
     * </ul>
     */
    @Bean
    @ConditionalOnBean(RedissonClient.class)
    @ConditionalOnProperty(name = "app.idempotency.mode", havingValue = "redisson")
    public IdempotencyStore redissonIdempotencyStore(RedissonClient redissonClient, ObjectMapper objectMapper) {
        return new RedissonIdempotencyStore(redissonClient, objectMapper);
    }

    /**
     * ② 方案三（RedisTemplate 版）：需同时满足两个条件才会注册：
     * <ul>
     *   <li>配置文件设置了 {@code app.idempotency.mode=redis}；</li>
     *   <li>Spring 容器中存在 {@link StringRedisTemplate}。</li>
     * </ul>
     */
    @Bean
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnProperty(name = "app.idempotency.mode", havingValue = "redis")
    public IdempotencyStore redisIdempotencyStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        return new RedisIdempotencyStore(redisTemplate, objectMapper);
    }

    /**
     * ③ 方案二（数据库表兜底）：前两种 Redis 实现都未装配时（如默认未配、配成 db 或 lite 无 Redis 环境），
     * 由 {@code @ConditionalOnMissingBean(IdempotencyStore.class)} 自动注册独立幂等表实现，保证零外部依赖可运行。
     */
    @Bean
    @ConditionalOnMissingBean(IdempotencyStore.class)
    public IdempotencyStore databaseIdempotencyStore(IdempotencyRecordRepository repository) {
        return new DatabaseIdempotencyStore(repository);
    }
}
