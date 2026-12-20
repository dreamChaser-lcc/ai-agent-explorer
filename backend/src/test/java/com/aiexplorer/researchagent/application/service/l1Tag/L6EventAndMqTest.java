package com.aiexplorer.researchagent.application.service.l1Tag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.UpdateTagRequestDto;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.KafkaTagEventPublisher;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagEventConsumer;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagEventPublisher;
import com.aiexplorer.researchagent.shared.exception.TagNameDuplicateException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * L6 事件与 MQ 集成测试（覆盖验收标准 A1–A5：事务后发布 / 回滚不发 / 幂等消费 / DLT 死信 / 分区有序）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:l6test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("lite")
class L6EventAndMqTest {

    @Autowired
    private TagService tagService;

    @Autowired
    private TagEventConsumer tagEventConsumer;

    @Autowired
    private TagEventPublisher tagEventPublisher;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetCounter() {
        tagEventConsumer.resetProcessedSideEffectCount();
    }

    /** A1：事务提交后发事件 —— create / update / delete 均按顺序触发事件并落盘 tag_event_consumed。 */
    @Test
    void a1CrudShouldPublishEventsAfterTransactionCommit() {
        CreateTagRequestDto createDto = new CreateTagRequestDto();
        createDto.setName("事件标签-" + shortId());
        createDto.setDescription("初始");
        TagVo created = tagService.createTag(createDto);
        UUID tagId = UUID.fromString(created.id());

        UpdateTagRequestDto updateDto = new UpdateTagRequestDto();
        updateDto.setDescription("更新");
        updateDto.setVersion(0);
        tagService.updateTag(tagId, updateDto);

        tagService.deleteTag(tagId);

        List<String> eventTypes = jdbcTemplate.queryForList(
                "SELECT event_type FROM tag_event_consumed WHERE tag_id = ? AND status = 'PROCESSED' ORDER BY consumed_at ASC",
                String.class,
                tagId);
        assertThat(eventTypes).containsExactly(
                TagChangedEvent.TYPE_CREATED,
                TagChangedEvent.TYPE_UPDATED,
                TagChangedEvent.TYPE_DELETED);
    }

    /** A2：事务回滚不发事件 —— 重名抛异常回滚时，绝不能触发 AFTER_COMMIT 事件。 */
    @Test
    void a2RollbackShouldNotPublishEvent() {
        String name = "回滚测试-" + shortId();
        CreateTagRequestDto dto = new CreateTagRequestDto();
        dto.setName(name);
        dto.setDescription("first");
        tagService.createTag(dto);

        long countBefore = tagEventConsumer.getProcessedSideEffectCount();

        // 第二次创建同名标签 → 抛 TagNameDuplicateException 触发事务回滚
        assertThrows(TagNameDuplicateException.class, () -> tagService.createTag(dto));

        // 断言：回滚没有触发任何新事件
        assertThat(tagEventConsumer.getProcessedSideEffectCount()).isEqualTo(countBefore);
    }

    /** A3：消费端幂等 —— 同一 eventId 重复投递 3 次，下游副作用只执行 1 次，数据库仅存 1 条。 */
    @Test
    void a3DuplicateEventDeliveryShouldBeIdempotent() {
        UUID tagId = UUID.randomUUID();
        TagChangedEvent event = TagChangedEvent.of(TagChangedEvent.TYPE_CREATED, tagId, "幂等消费", 0);

        tagEventConsumer.handleEvent(event);
        tagEventConsumer.handleEvent(event);
        tagEventConsumer.handleEvent(event);

        assertThat(tagEventConsumer.getProcessedSideEffectCount()).isEqualTo(1);
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tag_event_consumed WHERE event_id = ?",
                Integer.class,
                event.eventId());
        assertThat(rows).isEqualTo(1);
    }

    /** A4：毒消息进 DLT 死信处理 —— 非法消息不阻塞主链路，落盘 status='DLT' + error_message。 */
    @Test
    void a4PoisonEventShouldRouteToDltAndRecordError() {
        UUID tagId = UUID.randomUUID();
        TagChangedEvent poisonEvent = TagChangedEvent.of(
                TagChangedEvent.TYPE_CREATED, tagId, TagEventConsumer.POISON_NAME_PREFIX + "-bad", 0);

        // 直接通过 LocalTagEventPublisher 投递（内部捕获毒消息异常并转入 handleDlt）
        tagEventPublisher.publish(poisonEvent);

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM tag_event_consumed WHERE event_id = ?",
                String.class,
                poisonEvent.eventId());
        String errorMessage = jdbcTemplate.queryForObject(
                "SELECT error_message FROM tag_event_consumed WHERE event_id = ?",
                String.class,
                poisonEvent.eventId());

        assertThat(status).isEqualTo(TagEventConsumer.STATUS_DLT);
        assertThat(errorMessage).contains("毒消息");
        assertThat(tagEventConsumer.getProcessedSideEffectCount()).isEqualTo(0);
    }

    /** A5：Kafka 分区有序性 —— 验证 KafkaTagEventPublisher 以 tagId 作为分区 Key 投递到 l1-tag-events。 */
    @Test
    @SuppressWarnings("unchecked")
    void a5KafkaPublisherShouldUseTagIdAsPartitionKey() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        KafkaTagEventPublisher publisher = new KafkaTagEventPublisher(kafkaTemplate, objectMapper);

        UUID tagId = UUID.randomUUID();
        TagChangedEvent event = TagChangedEvent.of(TagChangedEvent.TYPE_UPDATED, tagId, "有序标签", 1);
        publisher.publish(event);

        verify(kafkaTemplate).send(eq(TagEventPublisher.TOPIC), eq(tagId.toString()), anyString());
    }

    private String shortId() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
