package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.springframework.data.redis.core.StringRedisTemplate;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 幂等存储实现二：Redis（基于 {@link StringRedisTemplate} 的 {@code SET NX EX}）。
 *
 * <p><b>核心思想</b>：将 {@link IdempotencyRecordEntity} 序列化为 JSON 存入 Redis String，
 * 利用 {@code setIfAbsent(key, json, ttl)} 原子抢占占位，并由 Redis TTL 自动淘汰过期键。</p>
 *
 * <p>启用方式：配置 {@code app.idempotency.mode=redis} 且容器中有 {@link StringRedisTemplate}。</p>
 */
public class RedisIdempotencyStore implements IdempotencyStore {

    /** Redis Key 命名空间前缀：避免与缓存、锁等其他业务键冲突。 */
    private static final String KEY_PREFIX = "idem:tag:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisIdempotencyStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean tryAcquire(IdempotencyRecordEntity record, Duration ttl) {
        // 第 1 步：把占位实体（含 key、指纹、IN_PROGRESS、创建时间）序列化成 JSON 字符串
        String json = toJson(record);
        // 第 2 步：执行原子命令 SET idem:tag:<key> <json> NX EX <ttl>
        // NX 保证只有键不存在时才写入成功；EX 保证到期自动删除，不会永久占内存
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(KEY_PREFIX + record.getIdemKey(), json, ttl);
        // 第 3 步：拆箱防空指针（pipeline/事务模式下可能返回 null）
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public IdempotencyRecordEntity findByKey(String idemKey) {
        // 第 1 步：按拼接后的完整 key 从 Redis 读出 JSON 字符串
        String json = redisTemplate.opsForValue().get(KEY_PREFIX + idemKey);
        // 第 2 步：键不存在或已过期返回 null，否则反序列化为实体
        return json == null ? null : fromJson(json);
    }

    @Override
    public void markCompleted(String idemKey, int responseStatus, String responseBody, Duration ttl) {
        // 第 1 步：先取出原有占位记录（保留 requestFingerprint / createTime 等上下文）
        IdempotencyRecordEntity existing = findByKey(idemKey);
        if (existing == null) {
            return;
        }
        // 第 2 步：更新状态为 COMPLETED，并写入 HTTP 状态码和响应体 JSON 快照
        existing.setStatus(IdempotencyService.STATUS_COMPLETED);
        existing.setResponseStatus(responseStatus);
        existing.setResponseBody(responseBody);
        // 第 3 步：覆盖写回 Redis 并刷新 TTL（确保完成后的重放窗口为完整 ttl）
        redisTemplate.opsForValue().set(KEY_PREFIX + idemKey, toJson(existing), ttl);
    }

    @Override
    public void deleteByKey(String idemKey) {
        // 直接删除对应 Redis Key（用于异常回滚占位或清理僵尸占位）
        redisTemplate.delete(KEY_PREFIX + idemKey);
    }

    @Override
    public int deleteExpired(OffsetDateTime now) {
        // Redis 依靠 key 的 TTL 自动过期淘汰，无需定时扫描删除
        return 0;
    }

    /** 序列化：把 IdempotencyRecordEntity 转成 JSON 字符串存入 Redis。 */
    private String toJson(IdempotencyRecordEntity entity) {
        try {
            return objectMapper.writeValueAsString(entity);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Redis 幂等记录序列化失败", e);
        }
    }

    /** 反序列化：把从 Redis 读出的 JSON 字符串还原成 IdempotencyRecordEntity。 */
    private IdempotencyRecordEntity fromJson(String json) {
        try {
            return objectMapper.readValue(json, IdempotencyRecordEntity.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Redis 幂等记录反序列化失败", e);
        }
    }
}
