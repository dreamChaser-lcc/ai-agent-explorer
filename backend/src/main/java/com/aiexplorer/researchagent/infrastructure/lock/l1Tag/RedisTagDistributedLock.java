package com.aiexplorer.researchagent.infrastructure.lock.l1Tag;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Redis 分布式锁实现（L4：SET NX EX + UUID 防误删 + Lua 原子释放）。
 *
 * <p>仅在启用 Redis 缓存/Redis 模块且容器中存在 {@link StringRedisTemplate} 时由 {@link TagLockConfiguration} 注册。</p>
 */
public class RedisTagDistributedLock implements TagDistributedLock {

    private static final String KEY_PREFIX = "lock:tag:";

    /**
     * Lua 原子释放脚本：先 GET 校验 value 是否等于自己的 token，匹配才 DEL。
     * 避免"业务超时锁已过期 → 别人拿到新锁 → 自己执行完误删别人锁"的经典并发问题。
     */
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisTagDistributedLock(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public String tryLock(String lockKey, Duration ttl) {
        // 每次加锁生成唯一随机令牌（防误删：只有持有相同 token 的线程才能释放这把锁）
        String token = UUID.randomUUID().toString();
        // 对应 Redis 命令：SET lock:tag:<lockKey> <token> NX EX <ttl>，加锁与过期时间原子完成
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(KEY_PREFIX + lockKey, token, ttl);
        return Boolean.TRUE.equals(acquired) ? token : null;
    }

    @Override
    public boolean unlock(String lockKey, String token) {
        if (token == null) {
            return false;
        }
        // 通过 Lua 脚本在 Redis 服务端单线程内完成“校验归属 + 删除”，避免 GET 与 DEL 之间锁恰好过期
        Long result = redisTemplate.execute(
                UNLOCK_SCRIPT,
                Collections.singletonList(KEY_PREFIX + lockKey),
                token);
        return Long.valueOf(1L).equals(result);
    }
}
