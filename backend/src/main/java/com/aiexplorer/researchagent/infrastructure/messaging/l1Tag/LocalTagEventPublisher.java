package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import lombok.extern.slf4j.Slf4j;

/**
 * 本地降级事件发布器（L6：{@code lite} 无 Kafka 环境下自动兜底）。
 *
 * <p>直接把事件同步投递给 {@link TagEventConsumer}，若遇到不可恢复异常（如毒消息），
 * 自动转交 {@link TagEventConsumer#handleDlt(TagChangedEvent, String)} 模拟 Kafka DLT 行为，
 * 保证本地开发与自动化测试无需启动 Kafka 也能验证完整的“事务后发布 → 幂等消费 → 死信落盘”链路。</p>
 */
@Slf4j
public class LocalTagEventPublisher implements TagEventPublisher {

    private final TagEventConsumer consumer;

    public LocalTagEventPublisher(TagEventConsumer consumer) {
        this.consumer = consumer;
    }

    @Override
    public void publish(TagChangedEvent event) {
        try {
            consumer.handleEvent(event);
        } catch (RuntimeException ex) {
            log.warn("[L6-Local] 消费异常，模拟路由到 DLT eventId={} reason={}",
                    event.eventId(), ex.getMessage());
            consumer.handleDlt(event, ex.getMessage());
        }
    }
}
