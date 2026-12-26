package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.aiexplorer.researchagent.infrastructure.messaging.outbox.OutboxEventService;
import com.aiexplorer.researchagent.infrastructure.messaging.outbox.OutboxProperties;

import lombok.extern.slf4j.Slf4j;

/**
 * 事务后事件桥接器（L6 演进至 A4 Transactional Outbox 本地消息表模式）。
 *
 * <p><b>工作原理</b>：</p>
 * <ol>
 *   <li>{@code TagService} 在 {@code @Transactional} 方法内调用 {@code ApplicationEventPublisher.publishEvent}；</li>
 *   <li><b>A4 升级（{@code app.outbox.enabled=true}，默认）</b>：
 *       <ul>
 *         <li>{@code BEFORE_COMMIT} 阶段在<b>同一个数据库本地事务</b>内把事件写入 {@code outbox_event} 表（{@code PENDING}）；
 *             若业务事务回滚，本地消息表同步回滚，绝不产生幽灵消息；</li>
 *         <li>{@code AFTER_COMMIT} 阶段走快路径立刻尝试投递一次，成功则更新为 {@code SENT}；
 *             若此时进程崩溃或 Kafka 闪断，事件已持久化在 {@code outbox_event} 中，由定时补偿器自动重试至送达；</li>
 *       </ul>
 *   </li>
 *   <li><b>L6 兼容降级（{@code app.outbox.enabled=false}）</b>：直接于 {@code AFTER_COMMIT} 阶段发布事件。</li>
 * </ol>
 */
@Slf4j
@Component
public class TagEventOutboxBridge {

    private final TagEventPublisher eventPublisher;
    private final OutboxEventService outboxEventService;
    private final OutboxProperties outboxProperties;

    public TagEventOutboxBridge(
            TagEventPublisher eventPublisher,
            OutboxEventService outboxEventService,
            OutboxProperties outboxProperties) {
        this.eventPublisher = eventPublisher;
        this.outboxEventService = outboxEventService;
        this.outboxProperties = outboxProperties;
    }

    /** A4：在业务数据库事务提交前（同一事务内）原子写入本地消息表 outbox_event。 */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onTagChangedBeforeCommit(TagChangedEvent event) {
        if (!outboxProperties.isEnabled()) {
            return;
        }
        outboxEventService.recordPendingEvent(event);
    }

    /** 业务事务提交成功后：开启 Outbox 时走快路径投递，关闭时回退 L6 直投。 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTagChangedAfterCommit(TagChangedEvent event) {
        if (outboxProperties.isEnabled()) {
            log.debug("[A4-Outbox-Bridge] 事务已提交，触发快路径即时投递 eventId={} type={} tagId={}",
                    event.eventId(), event.eventType(), event.tagId());
            outboxEventService.tryDeliverImmediately(event.eventId());
            return;
        }
        log.debug("[L6-Bridge] 事务已提交，开始直投标签事件 eventId={} type={} tagId={}",
                event.eventId(), event.eventType(), event.tagId());
        eventPublisher.publish(event);
    }
}
