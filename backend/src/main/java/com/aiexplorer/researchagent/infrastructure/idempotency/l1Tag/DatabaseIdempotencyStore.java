package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.time.Duration;
import java.time.OffsetDateTime;

import org.springframework.dao.DuplicateKeyException;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;

/**
 * 幂等存储实现一：独立数据库表（{@code idempotency_record}，默认兜底方案）。
 *
 * <p>优点：依赖数据库 ACID 强一致、宕机不丢、零外部中间件依赖。</p>
 */
public class DatabaseIdempotencyStore implements IdempotencyStore {

    private final IdempotencyRecordRepository repository;

    public DatabaseIdempotencyStore(IdempotencyRecordRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean tryAcquire(IdempotencyRecordEntity record, Duration ttl) {
        try {
            // 第 1 步：向 idempotency_record 表插入 IN_PROGRESS 占位记录
            // （依赖主键 idem_key 的唯一约束做原子仲裁，多个并发请求只有一个能插入成功）
            repository.insert(record);
            return true;
        } catch (DuplicateKeyException e) {
            // 第 2 步：捕获主键冲突异常 → 说明同 key 已被其他请求占坑或已完成，返回 false 交由上层查库判断
            return false;
        }
    }

    @Override
    public IdempotencyRecordEntity findByKey(String idemKey) {
        // 按主键 idem_key 精确查询记录（不存在返回 null）
        return repository.findByKey(idemKey);
    }

    @Override
    public void markCompleted(String idemKey, int responseStatus, String responseBody, Duration ttl) {
        // 业务执行成功后：把状态更新为 COMPLETED，并落盘 HTTP 状态码与响应 JSON 快照
        // （数据库表靠 insert 时写入的 expire_time 字段判断过期，此处无需额外设置 ttl）
        repository.markCompleted(idemKey, responseStatus, responseBody);
    }

    @Override
    public void deleteByKey(String idemKey) {
        // 删除指定幂等键（用于：业务抛异常释放占位 / 清理已过期或超时的僵尸占位）
        repository.deleteByKey(idemKey);
    }

    @Override
    public int deleteExpired(OffsetDateTime now) {
        // 批量清理 expire_time < now 的历史过期记录，释放表与索引空间
        return repository.deleteExpired(now);
    }
}
