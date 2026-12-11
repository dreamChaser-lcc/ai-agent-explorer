package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 幂等存储实现三：Redisson（基于 {@link RedissonClient} 的 {@link RBucket}）。
 *
 * <p><b>核心思想</b>：与原生 RedisTemplate 相同，改用 Redisson 的 {@code RBucket.setIfAbsent(json, ttl)}
 * 原子占位与 {@code bucket.set(json, ttl)} 刷新快照，适合已经统一使用 Redisson 管理 Redis 连接的项目。</p>
 *
 * <p>启用方式：配置 {@code app.idempotency.mode=redisson} 且容器中有 {@link RedissonClient}。</p>
 */
public class RedissonIdempotencyStore implements IdempotencyStore {

    /** Redis Key 命名空间前缀：与 RedisIdempotencyStore 保持一致，便于平滑切换。 */
    private static final String KEY_PREFIX = "idem:tag:";

    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;

    public RedissonIdempotencyStore(RedissonClient redissonClient, ObjectMapper objectMapper) {
        this.redissonClient = redissonClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean tryAcquire(IdempotencyRecordEntity record, Duration ttl) {
        // 第 1 步：获取对应 key 的 RBucket 句柄（Redisson 对 Redis String 类型的对象封装）
        RBucket<String> bucket = redissonClient.getBucket(KEY_PREFIX + record.getIdemKey());
        // 第 2 步：setIfAbsent(json, ttl) 等价于 SET NX EX，原子抢占占位并设置过期时间
        return bucket.setIfAbsent(toJson(record), ttl);
    }

    @Override
    public IdempotencyRecordEntity findByKey(String idemKey) {
        // 第 1 步：通过 RBucket 读取 JSON 字符串
        RBucket<String> bucket = redissonClient.getBucket(KEY_PREFIX + idemKey);
        String json = bucket.get();
        // 第 2 步：不存在返回 null，否则反序列化还原实体
        return json == null ? null : fromJson(json);
    }

    @Override
    public void markCompleted(String idemKey, int responseStatus, String responseBody, Duration ttl) {
        // 第 1 步：读取当前占位记录 JSON
        RBucket<String> bucket = redissonClient.getBucket(KEY_PREFIX + idemKey);
        String json = bucket.get();
        if (json == null) {
            return;
        }
        // 第 2 步：反序列化后补全 COMPLETED 状态和响应快照
        IdempotencyRecordEntity existing = fromJson(json);
        existing.setStatus(IdempotencyService.STATUS_COMPLETED);
        existing.setResponseStatus(responseStatus);
        existing.setResponseBody(responseBody);
        // 第 3 步：写回 Redisson 并刷新过期时间
        bucket.set(toJson(existing), ttl);
    }

    @Override
    public void deleteByKey(String idemKey) {
        // 删除对应 RBucket（释放占位或清理过期/僵尸记录）
        redissonClient.getBucket(KEY_PREFIX + idemKey).delete();
    }

    @Override
    public int deleteExpired(OffsetDateTime now) {
        // Redisson 写入时已设置 TTL，由 Redis 服务端自动淘汰过期键
        return 0;
    }

    /** 序列化：把 IdempotencyRecordEntity 转成 JSON 字符串。 */
    private String toJson(IdempotencyRecordEntity entity) {
        try {
            return objectMapper.writeValueAsString(entity);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Redisson 幂等记录序列化失败", e);
        }
    }

    /** 反序列化：把 JSON 字符串还原成 IdempotencyRecordEntity。 */
    private IdempotencyRecordEntity fromJson(String json) {
        try {
            return objectMapper.readValue(json, IdempotencyRecordEntity.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Redisson 幂等记录反序列化失败", e);
        }
    }
}
