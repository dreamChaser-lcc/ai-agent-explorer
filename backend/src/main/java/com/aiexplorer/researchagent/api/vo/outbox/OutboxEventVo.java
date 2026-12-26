package com.aiexplorer.researchagent.api.vo.outbox;

import java.time.OffsetDateTime;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.outbox.OutboxEventEntity;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A4 本地消息表事件视图对象（HTTP 响应 VO）。
 */
@Schema(description = "本地消息表（Outbox）事件记录")
public record OutboxEventVo(
        @Schema(description = "记录主键 UUID", example = "550e8400-e29b-41d4-a716-446655440000")
        String id,
        @Schema(description = "全局唯一业务事件 ID（消费端幂等去重主键）", example = "c3f1d8c2-1234-4a5b-9c8d-001122334455")
        String eventId,
        @Schema(description = "聚合根类型", example = "TAG")
        String aggregateType,
        @Schema(description = "聚合根 ID（作为 Kafka 分区 Key 保证同聚合有序）")
        String aggregateId,
        @Schema(description = "事件类型", example = "CREATED")
        String eventType,
        @Schema(description = "目标 Kafka Topic", example = "l1-tag-events")
        String topic,
        @Schema(description = "投递状态：PENDING / SENT / DEAD", example = "SENT")
        String status,
        @Schema(description = "已重试次数", example = "0")
        Integer retryCount,
        @Schema(description = "最大允许重试次数", example = "5")
        Integer maxRetries,
        @Schema(description = "下次允许退避重试时间")
        OffsetDateTime nextRetryAt,
        @Schema(description = "最近一次投递失败原因摘要（成功时为 null）")
        String lastError,
        @Schema(description = "事件创建时间")
        OffsetDateTime createdAt,
        @Schema(description = "成功投递时间")
        OffsetDateTime sentAt) {

    public static OutboxEventVo from(OutboxEventEntity entity) {
        return new OutboxEventVo(
                entity.getId() == null ? null : entity.getId().toString(),
                entity.getEventId(),
                entity.getAggregateType(),
                entity.getAggregateId(),
                entity.getEventType(),
                entity.getTopic(),
                entity.getStatus(),
                entity.getRetryCount(),
                entity.getMaxRetries(),
                entity.getNextRetryAt(),
                entity.getLastError(),
                entity.getCreatedAt(),
                entity.getSentAt());
    }
}
