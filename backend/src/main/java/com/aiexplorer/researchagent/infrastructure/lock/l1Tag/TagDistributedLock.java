package com.aiexplorer.researchagent.infrastructure.lock.l1Tag;

import java.time.Duration;

/**
 * 跨操作互斥锁抽象（L4：分布式锁 vs 单机锁）。
 *
 * <p><b>设计说明</b>：</p>
 * <ul>
 *   <li>生产多实例（开启 Redis 时）：使用 {@code RedisTagDistributedLock}（{@code SET key val NX EX} + Lua 原子释放）；</li>
 *   <li>本地 lite/dev（无 Redis 时）：降级为 {@code LocalTagDistributedLock}（{@code ReentrantLock}，仅单机进程内互斥）。</li>
 * </ul>
 */
public interface TagDistributedLock {

    /**
     * 尝试加锁，成功返回锁令牌（用于安全释放，防止误删别人持有的锁）；失败返回 {@code null}。
     */
    String tryLock(String lockKey, Duration ttl);

    /**
     * 释放锁（仅当锁的持有者令牌匹配时才释放）。
     *
     * @return {@code true} 表示释放成功；{@code false} 表示锁已过期或不属于当前持有者
     */
    boolean unlock(String lockKey, String token);
}
