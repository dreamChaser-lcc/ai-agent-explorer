package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * Kafka 标签事件发布器（L6 生产实现 + A4 同步等待 Broker ACK 加固）。
 *
 * <p><b>分区有序保证</b>：调用 {@code kafkaTemplate.send(TOPIC, key, payload)} 时，
 * 将 {@code event.tagId()} 作为分区 Key，确保同一个标签的多次变更（CREATED/UPDATED/DELETED）
 * 必然落入同一个 Partition，避免乱序消费。</p>
 *
 * <p><b>A4 可靠发送加固</b>：同步等待 Kafka Broker ACK（超时 5 秒），若发送失败或 Broker 不可达，
 * 立即抛出运行时异常，让上层 Outbox 将消息留存为 {@code PENDING} 并按指数退避自动重投。</p>
 */
@Slf4j
public class KafkaTagEventPublisher implements TagEventPublisher {

    private static final long SEND_TIMEOUT_SECONDS = 5L;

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
        CompletableFuture<SendResult<String, String>> future = kafkaTemplate.send(TOPIC, partitionKey, payload);
        // 第 3 步（A4 加固）：真实 Kafka 环境同步等待 Broker ACK（兼容纯 Mock 测试 future == null）
        if (future != null) {
            try {
                SendResult<String, String> result = future.get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (result != null && result.getRecordMetadata() != null) {
                    log.info("[L6-Kafka] 已收到 Broker ACK topic={} partition={} offset={} key={} eventId={} type={}",
                            TOPIC,
                            result.getRecordMetadata().partition(),
                            result.getRecordMetadata().offset(),
                            partitionKey,
                            event.eventId(),
                            event.eventType());
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Kafka 发送等待 Broker ACK 被中断: eventId=" + event.eventId(), e);
            } catch (ExecutionException | TimeoutException e) {
                throw new IllegalStateException("Kafka 发送未收到 Broker ACK: eventId=" + event.eventId(), e);
            }
        }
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
