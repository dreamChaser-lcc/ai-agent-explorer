package com.aiexplorer.researchagent.infrastructure.lock.l1Tag;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 单机降级锁实现（L4：无 Redis 的 lite/dev 环境下用 {@link ReentrantLock} 替代）。
 *
 * <p><b>注意与分布式锁的差异</b>：仅在当前 JVM 进程内互斥，多实例部署时无法跨进程互斥。</p>
 */
public class LocalTagDistributedLock implements TagDistributedLock {

    /** 按 lockKey 维护对应的本地可重入锁，避免不同业务键互相阻塞。 */
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    /** 记录当前持有锁的令牌，模拟 Redis 分布式锁的“校验归属再释放”语义。 */
    private final Map<String, String> lockTokens = new ConcurrentHashMap<>();

    @Override
    public String tryLock(String lockKey, Duration ttl) {
        ReentrantLock lock = locks.computeIfAbsent(lockKey, k -> new ReentrantLock());
        try {
            // 非阻塞立即尝试抢锁（0ms 超时），抢不到直接返回 null
            if (!lock.tryLock(0, TimeUnit.MILLISECONDS)) {
                return null;
            }
            String token = UUID.randomUUID().toString();
            lockTokens.put(lockKey, token);
            return token;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @Override
    public boolean unlock(String lockKey, String token) {
        if (token == null) {
            return false;
        }
        ReentrantLock lock = locks.get(lockKey);
        // 必须由当前持锁线程释放，且 token 匹配才能解锁
        if (lock == null || !lock.isHeldByCurrentThread()) {
            return false;
        }
        String currentToken = lockTokens.get(lockKey);
        if (!token.equals(currentToken)) {
            return false;
        }
        lockTokens.remove(lockKey);
        lock.unlock();
        return true;
    }
}
