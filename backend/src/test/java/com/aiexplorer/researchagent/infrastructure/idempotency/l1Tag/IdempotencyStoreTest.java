package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.junit.jupiter.api.Test;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Redis / Redisson 幂等存储实现单元测试（L4：纯 Mockito，不依赖外部 Redis）。
 */
class IdempotencyStoreTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    @SuppressWarnings("unchecked")
    void redisStoreShouldAcquireFindAndComplete() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        RedisIdempotencyStore store = new RedisIdempotencyStore(redisTemplate, objectMapper);
        IdempotencyRecordEntity record = buildRecord("k-redis");
        Duration ttl = Duration.ofHours(24);

        // 1. SET NX EX 抢占成功
        when(valueOps.setIfAbsent(eq("idem:tag:k-redis"), anyString(), eq(ttl))).thenReturn(true);
        assertThat(store.tryAcquire(record, ttl)).isTrue();

        // 2. 标记完成会读取当前记录并刷新为 COMPLETED + TTL
        when(valueOps.get("idem:tag:k-redis")).thenAnswer(inv -> objectMapper.writeValueAsString(record));
        store.markCompleted("k-redis", 201, "{\"id\":\"1\"}", ttl);
        verify(valueOps).set(eq("idem:tag:k-redis"), anyString(), eq(ttl));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redissonStoreShouldAcquireFindAndComplete() {
        RedissonClient redissonClient = mock(RedissonClient.class);
        RBucket<String> bucket = mock(RBucket.class);
        when(redissonClient.<String>getBucket("idem:tag:k-redisson")).thenReturn(bucket);

        RedissonIdempotencyStore store = new RedissonIdempotencyStore(redissonClient, objectMapper);
        IdempotencyRecordEntity record = buildRecord("k-redisson");
        Duration ttl = Duration.ofHours(24);

        // 1. RBucket.setIfAbsent 抢占成功
        when(bucket.setIfAbsent(anyString(), eq(ttl))).thenReturn(true);
        assertThat(store.tryAcquire(record, ttl)).isTrue();

        // 2. 标记完成会更新状态并通过 bucket.set 刷新 TTL
        when(bucket.get()).thenAnswer(inv -> objectMapper.writeValueAsString(record));
        store.markCompleted("k-redisson", 201, "{\"id\":\"2\"}", ttl);
        verify(bucket).set(any(String.class), eq(ttl));
    }

    private IdempotencyRecordEntity buildRecord(String key) {
        IdempotencyRecordEntity entity = new IdempotencyRecordEntity();
        entity.setIdemKey(key);
        entity.setRequestFingerprint("fp-1");
        entity.setStatus(IdempotencyService.STATUS_IN_PROGRESS);
        OffsetDateTime now = OffsetDateTime.now();
        entity.setCreateTime(now);
        entity.setExpireTime(now.plusHours(24));
        return entity;
    }
}
