package com.aiexplorer.researchagent.infrastructure.messaging.l1Tag;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.extern.slf4j.Slf4j;

/**
 * 事务后事件桥接器（L6：解决“数据库事务回滚却已发 MQ”的经典一致性坑）。
 *
 * <p><b>工作原理</b>：</p>
 * <ol>
 *   <li>{@code TagService} 在 {@code @Transactional} 方法内调用 {@code ApplicationEventPublisher.publishEvent}；</li>
 *   <li>Spring 不会立刻执行本方法，而是把事件挂到当前事务的回调队列里；</li>
 *   <li>只有当数据库事务真正 {@code COMMIT} 成功后（{@code TransactionPhase.AFTER_COMMIT}），
 *       Spring 才触发本方法，将事件发给 {@link TagEventPublisher}（Kafka 或本地降级总线）；</li>
 *   <li>如果事务抛异常回滚，本方法<b>根本不会被调用</b>，彻底杜绝“幽灵消息”。</li>
 * </ol>
 */
@Slf4j
@Component
public class TagEventOutboxBridge {

    private final TagEventPublisher eventPublisher;

    public TagEventOutboxBridge(TagEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTagChangedAfterCommit(TagChangedEvent event) {
        log.debug("[L6-Bridge] 事务已提交，开始发布标签事件 eventId={} type={} tagId={}",
                event.eventId(), event.eventType(), event.tagId());
        eventPublisher.publish(event);
    }
}
