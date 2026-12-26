package com.aiexplorer.researchagent.infrastructure.messaging.outbox;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagEventPublisher;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.outbox.OutboxEventEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.outbox.OutboxEventMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * A4 Transactional Outbox 本地消息表核心编排服务。
 *
 * <p><b>核心架构原则</b>：</p>
 * <ol>
 *   <li>{@link #recordPendingEvent(TagChangedEvent)} 在业务 {@code @Transactional} 的
 *       {@code BEFORE_COMMIT} 阶段执行，与业务表写入共享同一个本地事务（同生共死，绝不产生幽灵消息）；</li>
 *   <li>{@link #deliverRecord(OutboxEventEntity)} <b>刻意不加 {@code @Transactional}</b>：
 *       严禁把 Kafka 网络 IO 包在数据库长事务里！发送成功后再做极短的单行状态更新（{@code PENDING → SENT}）；</li>
 *   <li>若投递瞬间进程崩溃或 MQ 闪断，记录留存为 {@code PENDING}，由定时补偿器按指数退避重投；
 *       即使极端情况下出现“已发 MQ 但来不及改 SENT 就宕机”导致的重复投递，也由 L6 消费端
 *       {@code tag_event_consumed} 主键幂等表兜底去重。</li>
 * </ol>
 */
@Slf4j
@Service
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxEventService {

    public static final String AGGREGATE_TYPE_TAG = "TAG";

    private final OutboxEventMapper outboxEventMapper;
    private final TagEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final OutboxProperties properties;

    public OutboxEventService(
            OutboxEventMapper outboxEventMapper,
            TagEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            OutboxProperties properties) {
        this.outboxEventMapper = outboxEventMapper;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * ① 同事务原子落盘：将领域事件序列化为 JSON，以 PENDING 状态写入 {@code outbox_event}。
     */
    public OutboxEventEntity recordPendingEvent(TagChangedEvent event) {
        OffsetDateTime now = OffsetDateTime.now();
        OutboxEventEntity entity = OutboxEventEntity.builder()
                .id(UUID.randomUUID())
                .eventId(event.eventId())
                .aggregateType(AGGREGATE_TYPE_TAG)
                .aggregateId(event.tagId())
                .eventType(event.eventType())
                .topic(TagEventPublisher.TOPIC)
                .payload(serialize(event))
                .status(OutboxEventEntity.STATUS_PENDING)
                .retryCount(0)
                .maxRetries(Math.max(1, properties.getMaxRetries()))
                .nextRetryAt(now)
                .lastError(null)
                .createdAt(now)
                .sentAt(null)
                .updatedAt(now)
                .build();
        outboxEventMapper.insert(entity);
        log.debug("[A4-Outbox] 同事务写入本地消息表 eventId={} type={} tagId={}",
                entity.getEventId(), entity.getEventType(), entity.getAggregateId());
        return entity;
    }

    /**
     * ② 事务提交后快路径（毫秒级送达）：立即尝试投递一次，失败时吞掉异常以免影响主业务返回，交由定时补偿兜底。
     */
    public boolean tryDeliverImmediately(String eventId) {
        OutboxEventEntity record = outboxEventMapper.selectByEventId(eventId);
        if (record == null || !OutboxEventEntity.STATUS_PENDING.equals(record.getStatus())) {
            return false;
        }
        return deliverRecord(record);
    }

    /**
     * ③ 定时/手工补偿扫描：拉取所有已到期的 PENDING 记录并逐条重试投递（含全局状态统计，供运维接口与测试使用）。
     */
    public RelaySummary relayPendingBatch() {
        List<OutboxEventEntity> readyList = outboxEventMapper.selectPendingReady(
                OffsetDateTime.now(), Math.max(1, properties.getBatchSize()));
        int sentCount = 0;
        int failedCount = 0;
        for (OutboxEventEntity record : readyList) {
            if (deliverRecord(record)) {
                sentCount++;
            } else {
                failedCount++;
            }
        }
        if (!readyList.isEmpty()) {
            log.info("[A4-Outbox-Relay] 补偿扫描完成 scanned={} sent={} failed={}",
                    readyList.size(), sentCount, failedCount);
        }
        return new RelaySummary(
                readyList.size(),
                sentCount,
                failedCount,
                outboxEventMapper.countByStatus(OutboxEventEntity.STATUS_PENDING),
                outboxEventMapper.countByStatus(OutboxEventEntity.STATUS_SENT),
                outboxEventMapper.countByStatus(OutboxEventEntity.STATUS_DEAD));
    }

    /**
     * ③-b 定时静默轮询专用：无到期记录时直接返回，避免每轮多执行 3 次 COUNT 查询刷屏。
     */
    public void relayPendingBatchQuietly() {
        List<OutboxEventEntity> readyList = outboxEventMapper.selectPendingReady(
                OffsetDateTime.now(), Math.max(1, properties.getBatchSize()));
        if (readyList.isEmpty()) {
            return;
        }
        int sentCount = 0;
        int failedCount = 0;
        for (OutboxEventEntity record : readyList) {
            if (deliverRecord(record)) {
                sentCount++;
            } else {
                failedCount++;
            }
        }
        log.info("[A4-Outbox-Relay] 定时补偿完成 scanned={} sent={} failed={}",
                readyList.size(), sentCount, failedCount);
    }

    /**
     * ④ 运维人工重放：将 DEAD 或 PENDING 事件重置并立即尝试投递一次。
     */
    public OutboxEventEntity retryEventManually(String eventId) {
        OutboxEventEntity existing = outboxEventMapper.selectByEventId(eventId);
        if (existing == null) {
            throw new IllegalArgumentException("未找到指定的 Outbox 事件: " + eventId);
        }
        if (OutboxEventEntity.STATUS_SENT.equals(existing.getStatus())) {
            return existing;
        }
        outboxEventMapper.resetForManualRetry(eventId, OffsetDateTime.now());
        tryDeliverImmediately(eventId);
        return outboxEventMapper.selectByEventId(eventId);
    }

    /** 查询最近的本地消息记录（支持按状态筛选）。 */
    public List<OutboxEventEntity> listRecentEvents(String status, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return outboxEventMapper.selectRecent(status, safeLimit);
    }

    /**
     * 投递单条 Outbox 记录：发 MQ（同步等 ACK）→ 成功改 SENT，失败按指数退避更新重试计数或转 DEAD。
     */
    boolean deliverRecord(OutboxEventEntity record) {
        OffsetDateTime now = OffsetDateTime.now();
        try {
            TagChangedEvent event = deserialize(record.getPayload());
            eventPublisher.publish(event);
            outboxEventMapper.markSent(record.getEventId(), now, now);
            log.info("[A4-Outbox] 事件投递成功并标记 SENT eventId={} topic={} retries={}",
                    record.getEventId(), record.getTopic(), record.getRetryCount());
            return true;
        } catch (RuntimeException ex) {
            int nextRetryCount = (record.getRetryCount() == null ? 0 : record.getRetryCount()) + 1;
            int maxRetries = record.getMaxRetries() == null ? properties.getMaxRetries() : record.getMaxRetries();
            boolean exhausted = nextRetryCount >= maxRetries;
            String nextStatus = exhausted ? OutboxEventEntity.STATUS_DEAD : OutboxEventEntity.STATUS_PENDING;
            // 指数退避：base * 2^(retry-1)，上限封顶 300 秒防止间隔过大
            long backoffSeconds = Math.min(300L, properties.getBaseBackoffSeconds() * (1L << Math.min(nextRetryCount - 1, 8)));
            OffsetDateTime nextRetryAt = now.plusSeconds(backoffSeconds);
            String errorMsg = truncateError(ex);

            outboxEventMapper.markRetryFailed(
                    record.getEventId(), nextStatus, nextRetryCount, nextRetryAt, errorMsg, now);

            if (exhausted) {
                log.error("[A4-Outbox] 事件重试耗尽转入 DEAD 告警 eventId={} retryCount={}/{} error={}",
                        record.getEventId(), nextRetryCount, maxRetries, errorMsg);
            } else {
                log.warn("[A4-Outbox] 事件投递失败，将在 {}s 后退避重试 eventId={} retryCount={}/{} error={}",
                        backoffSeconds, record.getEventId(), nextRetryCount, maxRetries, errorMsg);
            }
            return false;
        }
    }

    private String serialize(TagChangedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Outbox 事件序列化失败", e);
        }
    }

    private TagChangedEvent deserialize(String payload) {
        try {
            return objectMapper.readValue(payload, TagChangedEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Outbox 事件反序列化失败", e);
        }
    }

    private String truncateError(Throwable ex) {
        String raw = ex.getClass().getSimpleName() + ": " + (ex.getMessage() == null ? "" : ex.getMessage());
        return raw.length() > 500 ? raw.substring(0, 500) : raw;
    }

    /** 单轮补偿投递统计结果。 */
    public record RelaySummary(
            int scanned,
            int sent,
            int failed,
            long totalPending,
            long totalSent,
            long totalDead) {
    }
}
