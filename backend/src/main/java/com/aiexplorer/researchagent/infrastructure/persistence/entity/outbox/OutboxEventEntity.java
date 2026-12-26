package com.aiexplorer.researchagent.infrastructure.persistence.entity.outbox;

import java.time.OffsetDateTime;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A4 本地消息表持久化对象（纯 POJO，对应表 {@code outbox_event}，由 MyBatis 管理）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OutboxEventEntity {

    /** 待投递 / 等待退避重试。 */
    public static final String STATUS_PENDING = "PENDING";

    /** 已成功投递至 MQ（已收到 Broker ACK 或本地总线处理完毕）。 */
    public static final String STATUS_SENT = "SENT";

    /** 超过最大重试次数，转入人工介入告警态（可通过运维接口重放）。 */
    public static final String STATUS_DEAD = "DEAD";

    private UUID id;
    private String eventId;
    private String aggregateType;
    private String aggregateId;
    private String eventType;
    private String topic;
    private String payload;
    private String status;
    private Integer retryCount;
    private Integer maxRetries;
    private OffsetDateTime nextRetryAt;
    private String lastError;
    private OffsetDateTime createdAt;
    private OffsetDateTime sentAt;
    private OffsetDateTime updatedAt;
}
