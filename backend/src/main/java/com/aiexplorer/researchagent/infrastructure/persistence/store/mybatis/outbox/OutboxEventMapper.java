package com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.outbox;

import java.time.OffsetDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.outbox.OutboxEventEntity;

/**
 * A4 本地消息表（{@code outbox_event}）MyBatis Mapper 接口（SQL 见 {@code mapper/outbox/OutboxEventMapper.xml}）。
 */
@Mapper
public interface OutboxEventMapper {

    /** 在业务本地事务内原子插入一条 PENDING 状态事件。 */
    int insert(@Param("po") OutboxEventEntity po);

    /** 按全局唯一 eventId 查询单条本地消息记录。 */
    OutboxEventEntity selectByEventId(@Param("eventId") String eventId);

    /** 拉取已到期（next_retry_at <= now）的待投递事件，按创建时间升序保证投递顺序。 */
    List<OutboxEventEntity> selectPendingReady(
            @Param("now") OffsetDateTime now,
            @Param("limit") int limit);

    /** 按可选状态分页查看最近的本地消息记录（供运维排查与自测观测）。 */
    List<OutboxEventEntity> selectRecent(
            @Param("status") String status,
            @Param("limit") int limit);

    /** 投递成功：原子将状态从 PENDING 更新为 SENT（带状态条件防并发重复更新）。 */
    int markSent(
            @Param("eventId") String eventId,
            @Param("sentAt") OffsetDateTime sentAt,
            @Param("updatedAt") OffsetDateTime updatedAt);

    /** 投递失败：递增重试次数、记录错误摘要，按是否超限决定保留 PENDING（指数退避）或置为 DEAD。 */
    int markRetryFailed(
            @Param("eventId") String eventId,
            @Param("status") String status,
            @Param("retryCount") int retryCount,
            @Param("nextRetryAt") OffsetDateTime nextRetryAt,
            @Param("lastError") String lastError,
            @Param("updatedAt") OffsetDateTime updatedAt);

    /** 人工重放：将 DEAD 或待重试记录重置为 PENDING 并立刻到期，供补偿器重新投递。 */
    int resetForManualRetry(
            @Param("eventId") String eventId,
            @Param("now") OffsetDateTime now);

    /** 按状态统计条数（供运维汇总观测）。 */
    long countByStatus(@Param("status") String status);
}
