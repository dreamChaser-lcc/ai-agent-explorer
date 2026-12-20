package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import org.springframework.kafka.core.KafkaTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * Kafka 标签事件发布器（L6 生产实现）。
 *
 * <p><b>分区有序保证</b>：调用 {@code kafkaTemplate.send(TOPIC, key, payload)} 时，
 * 将 {@code event.tagId()} 作为分区 Key，确保同一个标签的多次变更（CREATED/UPDATED/DELETED）
 * 必然落入同一个 Partition，避免乱序消费。</p>
 */
@Slf4j
public class KafkaTagEventPublisher implements TagEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public KafkaTagEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publish(TagChangedEvent event) {
        // 第 1 步：把事件对象序列化为 JSON 字符串
        String payload = toJson(event);
        // 第 2 步：以 tagId 作为 Kafka 分区 Key 发送到主主题 l1-tag-events
        String partitionKey = event.tagId() != null ? event.tagId() : event.eventId();
        kafkaTemplate.send(TOPIC, partitionKey, payload);
        log.info("[L6-Kafka] 已发送标签事件 topic={} key={} eventId={} type={}",
                TOPIC, partitionKey, event.eventId(), event.eventType());
    }

    private String toJson(TagChangedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("TagChangedEvent 序列化失败", e);
        }
    }
}
