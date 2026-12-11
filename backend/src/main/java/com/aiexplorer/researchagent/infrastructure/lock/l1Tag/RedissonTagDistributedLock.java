package com.aiexplorer.researchagent.infrastructure.lock.l1Tag;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

/**
 * Redisson 分布式锁实现（L4：生产推荐方案）。
 *
 * <p><b>与自己实现的 RedisTagDistributedLock 的对比</b>：</p>
 * <table border="1">
 *   <tr><th>能力</th><th>RedisTagDistributedLock（自己写）</th><th>RedissonTagDistributedLock</th></tr>
 *   <tr><td>加锁/释放</td><td>SET NX EX + Lua</td><td>RLock.lock/unlock</td></tr>
 *   <tr><td>看门狗（自动续期）</td><td>❌ 需自己实现</td><td>✅ 内置</td></tr>
 *   <tr><td>可重入</td><td>❌ 需自己维护计数</td><td>✅ 内置</td></tr>
 *   <tr><td>防误删</td><td>Lua 校验 value</td><td>✅ 内置</td></tr>
 *   <tr><td>公平锁/读写锁</td><td>❌</td><td>✅ getFairLock/getReadWriteLock</td></tr>
 * </table>
 *
 * <p><b>看门狗说明</b>：{@code tryLock(waitTime, leaseTime, unit)} 中 leaseTime 传 {@code -1}
 * 表示启用看门狗（默认每 10s 续期到 30s）；传正数则到期自动释放（不再续期）。</p>
 */
public class RedissonTagDistributedLock implements TagDistributedLock {

    /** 锁 key 前缀（与 RedisTagDistributedLock 保持一致）。 */
    private static final String KEY_PREFIX = "lock:tag:";

    private final RedissonClient redissonClient;

    public RedissonTagDistributedLock(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    @Override
    public String tryLock(String lockKey, Duration ttl) {
        RLock lock = redissonClient.getLock(KEY_PREFIX + lockKey);
        try {
            // ttl 作为租期（到期自动释放）；waitTime = 0（立即尝试，不等待）
            boolean acquired = lock.tryLock(0, ttl.toMillis(), TimeUnit.MILLISECONDS);
            return acquired ? lock.getName() : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @Override
    public boolean unlock(String lockKey, String token) {
        RLock lock = redissonClient.getLock(KEY_PREFIX + lockKey);
        // 只有当前线程持有锁才释放（Redisson 内置可重入计数 + 防误删）
        if (lock.isHeldByCurrentThread()) {
            lock.unlock();
            return true;
        }
        return false;
    }
}
