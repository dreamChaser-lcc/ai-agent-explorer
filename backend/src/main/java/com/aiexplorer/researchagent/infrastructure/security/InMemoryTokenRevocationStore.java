package com.aiexplorer.researchagent.infrastructure.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于本地内存的 JWT 黑名单兜底实现（单机 / {@code lite} 单元测试模式生效）。
 */
public class InMemoryTokenRevocationStore implements TokenRevocationStore {

    private final Map<String, Instant> revokedUntilMap = new ConcurrentHashMap<>();

    /** 将令牌 jti 及过期截止时刻写入内存 ConcurrentHashMap 黑名单。 */
    @Override
    public void revoke(String jti, Duration remainingTtl) {
        if (jti == null || jti.isBlank() || remainingTtl == null || remainingTtl.isZero() || remainingTtl.isNegative()) {
            return;
        }
        revokedUntilMap.put(jti, Instant.now().plus(remainingTtl));
    }

    /** 检查 jti 是否仍在黑名单有效期内（顺带惰性清理已自然过期的条目）。 */
    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        Instant expireAt = revokedUntilMap.get(jti);
        if (expireAt == null) {
            return false;
        }
        if (Instant.now().isAfter(expireAt)) {
            revokedUntilMap.remove(jti);
            return false;
        }
        return true;
    }
}
