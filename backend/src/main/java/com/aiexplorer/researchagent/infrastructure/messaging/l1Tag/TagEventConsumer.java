package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 标签事件消费者（L6：主消费 + 数据库幂等去重 + DLT 死信处理）。
 *
 * <p><b>核心防线</b>：</p>
 * <ol>
 *   <li><b>毒消息快速识别</b>：非法字段或毒消息直接抛 {@link IllegalArgumentException}，
 *       被全局 {@code KafkaErrorHandlingConfig} 标记为不可重试异常，立刻路由到 {@code l1-tag-events.DLT}，不卡死主分区；</li>
 *   <li><b>消费端幂等去重</b>：以 {@code event_id} 为主键插入 {@code tag_event_consumed} 表，
 *       Kafka 重复投递时捕获 {@link DuplicateKeyException} 直接跳过，确保下游副作用只执行一次；</li>
 *   <li><b>死信队列兜底</b>：{@link #onDltMessage(String)} 监听 {@code .DLT} 主题，落盘告警记录供人工排查重放。</li>
 * </ol>
 */
@Slf4j
@Component
public class TagEventConsumer {

    public static final String STATUS_PROCESSED = "PROCESSED";
    public static final String STATUS_DLT = "DLT";

    /** 毒消息模拟前缀（测试/演示用：遇到该前缀触发不可恢复异常以验证 DLT 链路）。 */
    public static final String POISON_NAME_PREFIX = "POISON_MSG";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    /** 记录本次进程实际执行下游副作用的次数（用于测试验证重复投递不会重复执行）。 */
    private final AtomicLong processedSideEffectCount = new AtomicLong(0);

    public TagEventConsumer(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /** Kafka 主主题消费入口（lite 环境下 auto-startup=false，不会尝试连 9092）。 */
    @KafkaListener(topics = TagEventPublisher.TOPIC, groupId = "l1-tag-consumer-group")
    public void onKafkaMessage(String payload) {
        TagChangedEvent event = parseEvent(payload);
        handleEvent(event);
    }

    /** Kafka 死信队列（.DLT）消费入口：记录毒消息以便人工排查。 */
    @KafkaListener(topics = TagEventPublisher.DLT_TOPIC, groupId = "l1-tag-dlt-group")
    public void onDltMessage(String payload) {
        try {
            TagChangedEvent event = parseEvent(payload);
            handleDlt(event, "Kafka 主链路重试耗尽或不可恢复异常进入 DLT");
        } catch (RuntimeException ex) {
            // 连 JSON 都无法解析的畸形报文，生成兜底 eventId 落盘
            TagChangedEvent malformed = new TagChangedEvent(
                    "malformed-" + UUID.randomUUID(), "UNKNOWN", null, null, null, OffsetDateTime.now().toString());
            handleDlt(malformed, "死信报文 JSON 解析失败: " + ex.getMessage());
        }
    }

    /**
     * 核心消费逻辑（Kafka 监听与本地降级发布器共用）。
     */
    public void handleEvent(TagChangedEvent event) {
        // 第 1 步：基础合法性校验（非法消息直接抛 IllegalArgumentException → 不重试直入 DLT）
        if (event == null || event.eventId() == null || event.eventId().isBlank()) {
            throw new IllegalArgumentException("标签事件缺少必填 eventId");
        }
        if (event.tagName() != null && event.tagName().startsWith(POISON_NAME_PREFIX)) {
            throw new IllegalArgumentException("检测到毒消息，拒绝消费并转入 DLT: " + event.tagName());
        }
        UUID tagUuid = parseTagUuid(event.tagId());

        // 第 2 步：消费端幂等去重 —— 尝试写入 tag_event_consumed（event_id 主键唯一仲裁）
        try {
            jdbcTemplate.update(
                    "INSERT INTO tag_event_consumed (event_id, event_type, tag_id, consumed_at, status, error_message) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    event.eventId(),
                    event.eventType(),
                    tagUuid,
                    OffsetDateTime.now(),
                    STATUS_PROCESSED,
                    null);
        } catch (DuplicateKeyException e) {
            // 主键冲突说明该 eventId 之前已成功消费过 → 直接忽略，保障幂等
            log.info("[L6-Consumer] 检测到重复消息，幂等跳过 eventId={} type={}", event.eventId(), event.eventType());
            return;
        }

        // 第 3 步：执行下游副作用（真实生产中这里是同步 ES、推送通知、刷新统计等）
        long count = processedSideEffectCount.incrementAndGet();
        log.info("[L6-Consumer] 消费标签事件成功 eventId={} type={} tagId={} name={} totalProcessed={}",
                event.eventId(), event.eventType(), event.tagId(), event.tagName(), count);
    }

    /**
     * 死信队列（DLT）落盘处理：记录失败原因，避免毒消息静默丢失。
     */
    public void handleDlt(TagChangedEvent event, String errorMessage) {
        String eventId = (event != null && event.eventId() != null && !event.eventId().isBlank())
                ? event.eventId()
                : "dlt-" + UUID.randomUUID();
        String eventType = (event != null && event.eventType() != null) ? event.eventType() : "UNKNOWN";
        UUID tagUuid = null;
        if (event != null && event.tagId() != null) {
            try {
                tagUuid = UUID.fromString(event.tagId());
            } catch (IllegalArgumentException ignored) {
                // 非法 UUID 留空，保留原始错误信息即可
            }
        }
        String truncatedError = errorMessage != null && errorMessage.length() > 500
                ? errorMessage.substring(0, 500)
                : errorMessage;

        try {
            jdbcTemplate.update(
                    "INSERT INTO tag_event_consumed (event_id, event_type, tag_id, consumed_at, status, error_message) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    eventId,
                    eventType,
                    tagUuid,
                    OffsetDateTime.now(),
                    STATUS_DLT,
                    truncatedError);
        } catch (DuplicateKeyException ignored) {
            // 死信重复投递同样幂等忽略
        }
        log.error("[L6-DLT] 死信消息已落盘待人工排查 eventId={} type={} error={}", eventId, eventType, truncatedError);
    }

    /** 返回当前进程累计执行的下游副作用次数（供测试断言幂等）。 */
    public long getProcessedSideEffectCount() {
        return processedSideEffectCount.get();
    }

    /** 重置内存计数器（仅测试隔离用）。 */
    public void resetProcessedSideEffectCount() {
        processedSideEffectCount.set(0);
    }

    private UUID parseTagUuid(String rawTagId) {
        if (rawTagId == null || rawTagId.isBlank()) {
            throw new IllegalArgumentException("标签事件缺少必填 tagId");
        }
        return UUID.fromString(rawTagId);
    }

    private TagChangedEvent parseEvent(String payload) {
        try {
            return objectMapper.readValue(payload, TagChangedEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("标签事件 JSON 反序列化失败", e);
        }
    }
}
