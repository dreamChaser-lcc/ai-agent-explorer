package com.aiexplorer.researchagent.api.vo.outbox;

import com.aiexplorer.researchagent.infrastructure.messaging.outbox.OutboxEventService;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A4 手动补偿投递执行结果视图对象（HTTP 响应 VO）。
 */
@Schema(description = "Outbox 本地消息表补偿投递结果汇总")
public record OutboxRelayResultVo(
        @Schema(description = "本轮扫描到的到期 PENDING 条数", example = "2")
        int scanned,
        @Schema(description = "本轮成功投递并标记 SENT 的条数", example = "2")
        int sent,
        @Schema(description = "本轮投递失败（退避或转 DEAD）的条数", example = "0")
        int failed,
        @Schema(description = "当前表内剩余 PENDING 总数", example = "0")
        long totalPending,
        @Schema(description = "当前表内累计 SENT 总数", example = "15")
        long totalSent,
        @Schema(description = "当前表内 DEAD 死信告警总数", example = "0")
        long totalDead) {

    public static OutboxRelayResultVo from(OutboxEventService.RelaySummary summary) {
        return new OutboxRelayResultVo(
                summary.scanned(),
                summary.sent(),
                summary.failed(),
                summary.totalPending(),
                summary.totalSent(),
                summary.totalDead());
    }
}
