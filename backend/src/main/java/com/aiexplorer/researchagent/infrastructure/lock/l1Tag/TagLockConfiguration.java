package com.aiexplorer.researchagent.infrastructure.lock.l1Tag;

import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 标签锁装配配置（L4）。
 *
 * <p><b>三档装配（按 {@code app.lock.type} 显式选择，避免条件推导互相抢）</b>：</p>
 * <ol>
 *   <li>{@code redisson} → {@link RedissonTagDistributedLock}（生产推荐：看门狗/可重入/公平锁）；</li>
 *   <li>{@code redis} → {@link RedisTagDistributedLock}（教学实现：SET NX EX + Lua）；</li>
 *   <li>{@code local}（默认）→ {@link LocalTagDistributedLock}（lite/dev 无 Redis 兜底）。</li>
 * </ol>
 *
 * <p>兜底逻辑：前两档都未装配时，{@code @ConditionalOnMissingBean(TagDistributedLock.class)} 自动注册单机锁。</p>
 */
@Configuration
public class TagLockConfiguration {

    /** ① Redisson（生产首选）：需 app.lock.type=redisson 且 RedissonClient 已创建
     *  （RedissonClient 由 redisson-spring-boot-starter 自动配置，前提是配置了 spring.data.redis）。 */
    @Bean
    @ConditionalOnBean(RedissonClient.class)
    @ConditionalOnProperty(name = "app.lock.type", havingValue = "redisson")
    public TagDistributedLock redissonTagDistributedLock(RedissonClient redissonClient) {
        return new RedissonTagDistributedLock(redissonClient);
    }

    /** ② 自己实现的 Redis 锁（教学对照）：需 app.lock.type=redis 且容器中有 StringRedisTemplate。 */
    @Bean
    @ConditionalOnBean(StringRedisTemplate.class)
    @ConditionalOnProperty(name = "app.lock.type", havingValue = "redis")
    public TagDistributedLock redisTagDistributedLock(StringRedisTemplate redisTemplate) {
        return new RedisTagDistributedLock(redisTemplate);
    }

    /** ③ 单机兜底：未装配任何分布式锁时（如 lite/dev 无 Redis 环境）自动降级为 ReentrantLock。 */
    @Bean
    @ConditionalOnMissingBean(TagDistributedLock.class)
    public TagDistributedLock localTagDistributedLock() {
        return new LocalTagDistributedLock();
    }
}
