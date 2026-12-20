package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 标签变更领域事件（L6）。
 *
 * <p><b>关键设计</b>：</p>
 * <ul>
 *   <li>{@code eventId}：全局唯一事件 ID（UUID），用于消费端写入 {@code tag_event_consumed} 主键去重（幂等）；</li>
 *   <li>{@code tagId}：作为 Kafka 消息分区 Key，保证同一标签的 CREATED → UPDATED → DELETED 严格有序；</li>
 *   <li>使用 Java {@code record}：事件一旦产生就是不可变事实，天然契合 record 语义。</li>
 * </ul>
 */
public record TagChangedEvent(
        String eventId,
        String eventType,
        String tagId,
        String tagName,
        Integer version,
        String occurredAt) {

    public static final String TYPE_CREATED = "CREATED";
    public static final String TYPE_UPDATED = "UPDATED";
    public static final String TYPE_DELETED = "DELETED";

    /** 快捷工厂方法：自动生成唯一 eventId 与当前时间戳。 */
    public static TagChangedEvent of(String eventType, UUID tagId, String tagName, Integer version) {
        return new TagChangedEvent(
                UUID.randomUUID().toString(),
                eventType,
                tagId == null ? null : tagId.toString(),
                tagName,
                version,
                OffsetDateTime.now().toString());
    }
}
