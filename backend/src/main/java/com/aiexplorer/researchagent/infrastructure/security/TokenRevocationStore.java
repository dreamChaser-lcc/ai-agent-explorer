package com.aiexplorer.researchagent.infrastructure.security;

import java.time.Duration;

/**
 * JWT 吊销（黑名单）存储抽象接口。
 *
 * <p>为什么无状态 JWT 还需要一个“黑名单存储”？（面试必问）</p>
 * <ul>
 *   <li>正常未登出的请求：仅查一次轻量的 {@code EXISTS} 或由短效 TTL 兜底；</li>
 *   <li>用户主动点“退出登录”或刷新轮换旧 Refresh Token 时：把该令牌的 {@code jti} 写入黑名单，
 *       且 <b>TTL 只设为令牌剩余有效时间</b>（自然过期后自动回收，黑名单不会无限膨胀）。</li>
 * </ul>
 *
 * <p>多态双实现：有 Redis 时用 {@link RedisTokenRevocationStore}（多节点集群共享吊销状态），
 * 无 Redis（如 {@code lite} 单测）时自动降级为 {@link InMemoryTokenRevocationStore}。</p>
 */
public interface TokenRevocationStore {

    /**
     * 将指定 {@code jti} 拉入黑名单，保留 {@code remainingTtl} 时长后自动过期。
     */
    void revoke(String jti, Duration remainingTtl);

    /**
     * 判断指定 {@code jti} 是否已被吊销。
     */
    boolean isRevoked(String jti);
}
