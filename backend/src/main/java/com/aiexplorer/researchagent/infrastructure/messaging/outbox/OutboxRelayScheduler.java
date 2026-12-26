package com.aiexplorer.researchagent.infrastructure.messaging.outbox;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * A4 本地消息表定时补偿扫描器（Relay Worker）。
 *
 * <p>当进程崩溃、重启或 Kafka 短暂不可用导致快路径投递失败时，本调度器按固定间隔扫描
 * {@code outbox_event} 中到期且状态为 {@code PENDING} 的记录并自动补发，确保消息 100% 最终送达。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = {"app.outbox.enabled", "app.outbox.relay-enabled"}, havingValue = "true", matchIfMissing = true)
public class OutboxRelayScheduler {

    private final OutboxEventService outboxEventService;

    public OutboxRelayScheduler(OutboxEventService outboxEventService) {
        this.outboxEventService = outboxEventService;
    }

    @Scheduled(
            fixedDelayString = "${app.outbox.poll-interval-ms:5000}",
            initialDelayString = "${app.outbox.initial-delay-ms:5000}")
    public void pollAndRelay() {
        try {
            outboxEventService.relayPendingBatchQuietly();
        } catch (RuntimeException ex) {
            log.error("[A4-Outbox-Relay] 定时补偿扫描发生未预期异常: {}", ex.getMessage(), ex);
        }
    }
}
