package com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag;

import java.time.OffsetDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;

/**
 * 幂等记录表（{@code idempotency_record}）的 MyBatis Mapper（L4）。
 */
@Mapper
public interface IdempotencyRecordMapper {

    /** 插入占位记录（IN_PROGRESS）；主键冲突会抛 DuplicateKeyException。 */
    int insert(@Param("po") IdempotencyRecordEntity po);

    /** 按幂等键查询。 */
    IdempotencyRecordEntity selectByKey(@Param("idemKey") String idemKey);

    /** 更新为 COMPLETED 并保存响应快照。 */
    int markCompleted(@Param("idemKey") String idemKey,
                      @Param("responseStatus") int responseStatus,
                      @Param("responseBody") String responseBody);

    /** 删除指定幂等键（业务失败回滚占位或清理过期记录）。 */
    int deleteByKey(@Param("idemKey") String idemKey);

    /** 清理已过期记录。 */
    int deleteExpired(@Param("now") OffsetDateTime now);
}
