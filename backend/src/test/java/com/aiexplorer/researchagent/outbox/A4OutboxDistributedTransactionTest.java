package com.aiexplorer.researchagent.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.application.service.l1Tag.TagService;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagEventConsumer;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagEventPublisher;
import com.aiexplorer.researchagent.infrastructure.messaging.outbox.OutboxEventService;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.outbox.OutboxEventEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.outbox.OutboxEventMapper;
import com.aiexplorer.researchagent.shared.exception.TagNameDuplicateException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A4 分布式事务（Transactional Outbox 本地消息表）全链路集成测试。
 *
 * <p>验收 4 大核心闭环：</p>
 * <ol>
 *   <li>业务事务回滚 → 本地消息表 {@code outbox_event} 同事务原子回滚（0 幽灵消息）；</li>
 *   <li>MQ 故障导致快路径投递失败 → 主业务正常落库，Outbox 留存 {@code PENDING} 并记录错误与指数退避时间；</li>
 *   <li>MQ 恢复后补偿投递 → 自动变 {@code SENT} 且消费端成功消费；</li>
 *   <li>超限转 {@code DEAD} 死信 + 运维人工重放 + 消费端幂等去重（副作用严格只执行 1 次）。</li>
 * </ol>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:a4outboxtest;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "app.outbox.enabled=true",
        "app.outbox.relay-enabled=false",
        "app.outbox.max-retries=2",
        "app.outbox.base-backoff-seconds=2"
})
@ActiveProfiles("lite")
class A4OutboxDistributedTransactionTest {

    @Autowired
    private TagService tagService;

    @Autowired
    private OutboxEventService outboxEventService;

    @Autowired
    private OutboxEventMapper outboxEventMapper;

    @Autowired
    private TagEventConsumer tagEventConsumer;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private TagEventPublisher tagEventPublisher;

    @BeforeEach
    void setUp() {
        doCallRealMethod().when(tagEventPublisher).publish(any(TagChangedEvent.class));
        tagEventConsumer.resetProcessedSideEffectCount();
    }

    /** 场景 1：业务事务回滚 → outbox_event 同步回滚，零幽灵消息。 */
    @Test
    void businessRollbackShouldAlsoRollbackOutboxEventAtomically() {
        String name = "outbox-rollback-" + shortId();
        CreateTagRequestDto dto = new CreateTagRequestDto();
        dto.setName(name);
        dto.setDescription("first");
        TagVo first = tagService.createTag(dto);

        Long beforeOutboxTotal = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_event", Long.class);
        assertThat(outboxEventMapper.selectRecent(OutboxEventEntity.STATUS_SENT, 20))
                .anyMatch(e -> first.id().equals(e.getAggregateId()));

        // 第二次插入同名标签 → 抛异常回滚整个本地事务
        assertThrows(TagNameDuplicateException.class, () -> tagService.createTag(dto));

        Long afterOutboxTotal = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_event", Long.class);
        assertThat(afterOutboxTotal).isEqualTo(beforeOutboxTotal);
    }

    /** 场景 2 + 3：模拟 MQ 故障 → Outbox 留存 PENDING 与退避时间 → MQ 恢复后定时补偿成功变 SENT。 */
    @Test
    void mqFailureShouldKeepPendingAndRecoverViaOutboxRelay() {
        // ① 模拟 Kafka Broker 临时宕机
        doThrow(new IllegalStateException("模拟 Kafka Broker 连接超时"))
                .when(tagEventPublisher).publish(any(TagChangedEvent.class));

        CreateTagRequestDto dto = new CreateTagRequestDto();
        dto.setName("outbox-recover-" + shortId());
        dto.setDescription("MQ 故障时主业务仍应成功");
        TagVo created = tagService.createTag(dto);

        // ② 断言：主业务正常提交，且 outbox_event 落盘为 PENDING、retryCount=1、含失败摘要
        List<OutboxEventEntity> pendingList = outboxEventMapper.selectRecent(OutboxEventEntity.STATUS_PENDING, 20);
        OutboxEventEntity pending = pendingList.stream()
                .filter(e -> created.id().equals(e.getAggregateId()))
                .findFirst()
                .orElseThrow();
        assertThat(pending.getStatus()).isEqualTo(OutboxEventEntity.STATUS_PENDING);
        assertThat(pending.getRetryCount()).isEqualTo(1);
        assertThat(pending.getLastError()).contains("模拟 Kafka Broker 连接超时");
        assertThat(pending.getNextRetryAt()).isAfter(pending.getCreatedAt());
        assertThat(tagEventConsumer.getProcessedSideEffectCount()).isEqualTo(0);

        // ③ 模拟 MQ 恢复正常，并将 next_retry_at 拨回过去表示退避窗口到期
        doCallRealMethod().when(tagEventPublisher).publish(any(TagChangedEvent.class));
        jdbcTemplate.update(
                "UPDATE outbox_event SET next_retry_at = ? WHERE event_id = ?",
                OffsetDateTime.now().minusSeconds(5),
                pending.getEventId());

        OutboxEventService.RelaySummary summary = outboxEventService.relayPendingBatch();
        assertThat(summary.scanned()).isGreaterThanOrEqualTo(1);
        assertThat(summary.sent()).isGreaterThanOrEqualTo(1);
        assertThat(summary.failed()).isEqualTo(0);

        // ④ 断言：Outbox 已标记 SENT，且消费端成功消费并写入幂等表
        OutboxEventEntity sentRecord = outboxEventMapper.selectByEventId(pending.getEventId());
        assertThat(sentRecord.getStatus()).isEqualTo(OutboxEventEntity.STATUS_SENT);
        assertThat(sentRecord.getSentAt()).isNotNull();
        assertThat(sentRecord.getLastError()).isNull();
        assertThat(tagEventConsumer.getProcessedSideEffectCount()).isEqualTo(1);
    }

    /** 场景 4：重试超限转 DEAD + 运维人工重放恢复 + 消费端幂等防重。 */
    @Test
    void exhaustedRetriesShouldMarkDeadAndSupportManualRetryWithIdempotentConsumer() throws Exception {
        // ① 模拟持续故障，触发第 1 次快路径失败（retry=1/2）
        doThrow(new IllegalStateException("持续故障"))
                .when(tagEventPublisher).publish(any(TagChangedEvent.class));

        CreateTagRequestDto dto = new CreateTagRequestDto();
        dto.setName("outbox-dead-" + shortId());
        dto.setDescription("验证 DEAD 与人工重放");
        TagVo created = tagService.createTag(dto);

        OutboxEventEntity record = outboxEventMapper.selectRecent(OutboxEventEntity.STATUS_PENDING, 20).stream()
                .filter(e -> created.id().equals(e.getAggregateId()))
                .findFirst()
                .orElseThrow();

        // ② 模拟到期后第 2 次补偿仍失败 → 达到 maxRetries=2，转为 DEAD 死信告警态
        jdbcTemplate.update(
                "UPDATE outbox_event SET next_retry_at = ? WHERE event_id = ?",
                OffsetDateTime.now().minusSeconds(5),
                record.getEventId());
        outboxEventService.relayPendingBatch();

        OutboxEventEntity deadRecord = outboxEventMapper.selectByEventId(record.getEventId());
        assertThat(deadRecord.getStatus()).isEqualTo(OutboxEventEntity.STATUS_DEAD);
        assertThat(deadRecord.getRetryCount()).isEqualTo(2);

        // ③ 故障排除后，运维调用人工重放接口 → 恢复并成功变为 SENT
        doCallRealMethod().when(tagEventPublisher).publish(any(TagChangedEvent.class));
        OutboxEventEntity retried = outboxEventService.retryEventManually(record.getEventId());
        assertThat(retried.getStatus()).isEqualTo(OutboxEventEntity.STATUS_SENT);
        assertThat(tagEventConsumer.getProcessedSideEffectCount()).isEqualTo(1);

        // ④ 极端容灾模拟：即便发生重复投递，消费端凭 tag_event_consumed 主键幂等跳过，副作用仍为 1
        TagChangedEvent duplicateEvent = objectMapper.readValue(retried.getPayload(), TagChangedEvent.class);
        tagEventConsumer.handleEvent(duplicateEvent);
        assertThat(tagEventConsumer.getProcessedSideEffectCount()).isEqualTo(1);
    }

    private String shortId() {
        return UUID.randomUUID().toString().substring(0, 6);
    }
}
