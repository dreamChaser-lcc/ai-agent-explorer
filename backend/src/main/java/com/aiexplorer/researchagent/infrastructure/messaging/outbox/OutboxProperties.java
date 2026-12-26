package com.aiexplorer.researchagent.infrastructure.messaging.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Data;

/**
 * A4 Transactional Outbox 本地消息表配置属性（前缀 {@code app.outbox}）。
 */
@Data
@ConfigurationProperties(prefix = "app.outbox")
public class OutboxProperties {

    /**
     * 是否启用本地消息表（默认 true）：
     * <ul>
     *   <li>{@code true}：BEFORE_COMMIT 同事务写 {@code outbox_event} + AFTER_COMMIT 快路径投递 + 定时补偿；</li>
     *   <li>{@code false}：回退至 L6 纯内存 AFTER_COMMIT 直投模式。</li>
     * </ul>
     */
    private boolean enabled = true;

    /** 是否启用定时补偿扫描线程（单元测试可设为 false，由测试精准触发补偿时机）。 */
    private boolean relayEnabled = true;

    /** 定时补偿扫描间隔（毫秒，默认 5000ms）。 */
    private long pollIntervalMs = 5000;

    /** 单轮定时扫描最多拉取条数（防单批过大拖垮下游）。 */
    private int batchSize = 50;

    /** 最大重试次数（含首次快路径失败；达到上限后标记为 DEAD 告警）。 */
    private int maxRetries = 5;

    /** 指数退避基础秒数（第 k 次失败延迟 base * 2^(k-1) 秒，默认 2s → 4s → 8s → 16s）。 */
    private long baseBackoffSeconds = 2;
}
