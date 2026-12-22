package com.aiexplorer.researchagent.infrastructure.security;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 基于 Redis 的分布式 JWT 黑名单实现。
 *
 * <p>Key 格式：{@code sec:jwt:blacklist:<jti>}，Value 固定为 {@code "1"}，TTL = 令牌剩余有效期。
 * 这样在多实例 K8s 集群下，用户在节点 A 点登出，节点 B 也能立刻拒绝该旧令牌。</p>
 */
public class RedisTokenRevocationStore implements TokenRevocationStore {

    private static final String KEY_PREFIX = "sec:jwt:blacklist:";

    private final StringRedisTemplate stringRedisTemplate;

    public RedisTokenRevocationStore(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /** 将令牌唯一标识 jti 写入 Redis 黑名单并设置过期时间（剩余有效时长）。 */
    @Override
    public void revoke(String jti, Duration remainingTtl) {
        if (jti == null || jti.isBlank() || remainingTtl == null || remainingTtl.isZero() || remainingTtl.isNegative()) {
            return;
        }
        stringRedisTemplate.opsForValue().set(KEY_PREFIX + jti, "1", remainingTtl);
    }

    /** 查询 Redis 中是否存在对应黑名单 Key（存在即代表该令牌已主动登出或被轮换吊销）。 */
    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(stringRedisTemplate.hasKey(KEY_PREFIX + jti));
    }
}
