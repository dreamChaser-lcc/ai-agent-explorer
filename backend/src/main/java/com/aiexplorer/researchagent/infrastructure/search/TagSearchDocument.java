package com.aiexplorer.researchagent.infrastructure.search;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;

/**
 * Elasticsearch 索引文档模型（对应索引 {@code research_tags}）。
 */
public record TagSearchDocument(
        String id,
        String name,
        String description,
        String status,
        Integer version,
        String createTime,
        String updateTime) {

    /** 从 PostgreSQL 权威实体转换为 ES 文档（优先使用完整库快照防消息乱序覆盖）。 */
    public static TagSearchDocument fromEntity(TagEntity entity) {
        return new TagSearchDocument(
                entity.getId() == null ? null : entity.getId().toString(),
                entity.getName(),
                entity.getDescription(),
                entity.getStatus(),
                entity.getVersion(),
                entity.getCreateTime() == null ? null : entity.getCreateTime().toString(),
                entity.getUpdateTime() == null ? null : entity.getUpdateTime().toString());
    }

    /** 兜底转换：仅在事件快照可用时构造最小文档。 */
    public static TagSearchDocument fromEvent(TagChangedEvent event) {
        return new TagSearchDocument(
                event.tagId(),
                event.tagName(),
                "",
                "ACTIVE",
                event.version() == null ? 0 : event.version(),
                event.occurredAt(),
                event.occurredAt());
    }
}
