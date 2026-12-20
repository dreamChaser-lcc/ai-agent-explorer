package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 标签域消息队列配置类（L6：Topic 声明 + 发布器条件装配）。
 */
@Configuration
public class TagMessagingConfiguration {

    /** 声明主主题 l1-tag-events（3 分区保证并发度，同 tagId 进同一分区保证有序）。 */
    @Bean
    public NewTopic tagEventsTopic() {
        return TopicBuilder.name(TagEventPublisher.TOPIC)
                .partitions(3)
                .replicas(1)
                .build();
    }

    /** 声明死信主题 l1-tag-events.DLT（与主主题分区数一致，便于按分区排查毒消息）。 */
    @Bean
    public NewTopic tagEventsDltTopic() {
        return TopicBuilder.name(TagEventPublisher.DLT_TOPIC)
                .partitions(3)
                .replicas(1)
                .build();
    }

    /**
     * ① Kafka 模式：开启 app.kafka.enabled=true 时装配。
     *
     * <p>★ 不加 {@code @ConditionalOnBean(KafkaTemplate.class)}：Spring Boot 官方文档明确
     * {@code @ConditionalOnBean} 只在【自动配置类】里评估顺序可靠；放在普通 {@code @Configuration}
     * 里时，评估时 {@code KafkaAutoConfiguration} 可能还没注册 KafkaTemplate → 条件误判为 false
     * → 退化成 LocalTagEventPublisher（Kafka 消费者能连上、但生产者不走 Kafka 的根因）。</p>
     *
     * <p>{@code app.kafka.enabled=true} 只在 docker/kafka profile 开启（这些环境必有 KafkaTemplate），
     * 用开关判断足够；lite/dev 不设该开关 → 走 ② 本地降级。</p>
     */
    @Bean
    @ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
    public TagEventPublisher kafkaTagEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper) {
        return new KafkaTagEventPublisher(kafkaTemplate, objectMapper);
    }

    /** ② 本地降级模式：未启用 Kafka（如 lite/dev）时兜底装配本地发布器，零外部依赖可运行。 */
    @Bean
    @ConditionalOnMissingBean(TagEventPublisher.class)
    public TagEventPublisher localTagEventPublisher(TagEventConsumer consumer) {
        return new LocalTagEventPublisher(consumer);
    }
}
