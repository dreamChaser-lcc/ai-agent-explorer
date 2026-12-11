package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.time.OffsetDateTime;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;

/**
 * 幂等记录仓储接口（L4）。
 */
public interface IdempotencyRecordRepository {

    /** 插入占位记录；同 key 冲突抛 DuplicateKeyException。 */
    void insert(IdempotencyRecordEntity entity);

    /** 按幂等键查询；不存在返回 null。 */
    IdempotencyRecordEntity findByKey(String idemKey);

    /** 标记为 COMPLETED 并写入响应快照。 */
    void markCompleted(String idemKey, int responseStatus, String responseBody);

    /** 删除指定幂等键（失败清理或过期清理）。 */
    void deleteByKey(String idemKey);

    /** 清理已过期记录，返回清理条数。 */
    int deleteExpired(OffsetDateTime now);
}
