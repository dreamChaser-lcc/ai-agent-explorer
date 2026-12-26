package com.aiexplorer.researchagent.infrastructure.search;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagEventPublisher;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * A6 标签变更事件 -> Elasticsearch 实时增量同步消费者。
 *
 * <p><b>架构亮点（多消费组解耦）</b>：
 * 与 L6 原有的 {@code l1-tag-consumer-group} 各自独立订阅同一条 Kafka Topic（{@code l1-tag-events}），
 * 业务写接口与 Outbox 零改动，即自动获得“PostgreSQL 事务写库 -> Outbox -> Kafka -> ES 增量同步”能力。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.search.enabled", havingValue = "true")
public class TagSearchSyncConsumer {

    private final TagSearchService tagSearchService;
    private final ObjectMapper objectMapper;

    public TagSearchSyncConsumer(TagSearchService tagSearchService, ObjectMapper objectMapper) {
        this.tagSearchService = tagSearchService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TagEventPublisher.TOPIC, groupId = "a6-tag-es-sync-group")
    public void onTagChanged(String payload) {
        TagChangedEvent event;
        try {
            event = objectMapper.readValue(payload, TagChangedEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("ES 同步消费端解析标签事件 JSON 失败: " + e.getMessage(), e);
        }
        tagSearchService.syncFromEvent(event);
    }
}
