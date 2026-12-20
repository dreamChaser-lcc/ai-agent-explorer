package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

/**
 * 标签变更事件发布器策略接口（L6）。
 *
 * <p>通过 {@link TagMessagingConfiguration} 条件装配两种实现：</p>
 * <ul>
 *   <li>{@code app.kafka.enabled=true} → {@link KafkaTagEventPublisher}（发往 Kafka 集群）；</li>
 *   <li>默认 / {@code lite} 零依赖环境 → {@link LocalTagEventPublisher}（本地直连消费端，无需启动 Kafka）。</li>
 * </ul>
 */
public interface TagEventPublisher {

    /** 主主题名：标签变更事件流。 */
    String TOPIC = "l1-tag-events";

    /** 死信主题名：消费重试耗尽或遇到不可恢复异常（毒消息）时路由至此。 */
    String DLT_TOPIC = TOPIC + ".DLT";

    /** 发布标签变更事件。 */
    void publish(TagChangedEvent event);
}
