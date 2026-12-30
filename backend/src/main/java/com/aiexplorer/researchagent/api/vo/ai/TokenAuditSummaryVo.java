package com.aiexplorer.researchagent.api.vo.ai;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A9 用户 Token 用量与成本审计汇总 VO。
 */
@Schema(description = "用户 AI Token 消耗与成本审计汇总")
public record TokenAuditSummaryVo(
        @Schema(description = "用户标识", example = "demo-user")
        String userId,

        @Schema(description = "最近 24 小时累计消耗 Token 总数", example = "520")
        long last24hTotalTokens,

        @Schema(description = "最近记录累计估算成本（USD）", example = "0.000468")
        double recentEstimatedCostUsd,

        @Schema(description = "最近审计明细列表")
        List<AuditRecordVo> recentRecords
) {
    @Schema(description = "单条 Token 审计记录")
    public record AuditRecordVo(
            @Schema(description = "首选模型")
            String requestedModel,
            @Schema(description = "实际模型")
            String actualModel,
            @Schema(description = "是否降级")
            boolean degraded,
            @Schema(description = "输入 Token")
            int promptTokens,
            @Schema(description = "输出 Token")
            int completionTokens,
            @Schema(description = "总 Token")
            int totalTokens,
            @Schema(description = "估算费用（USD）")
            double estimatedCostUsd,
            @Schema(description = "状态（SUCCESS / DEGRADED_SUCCESS / STREAM_CANCELLED / BLOCKED_*）")
            String status,
            @Schema(description = "关联 TraceId")
            String traceId,
            @Schema(description = "记录时间")
            OffsetDateTime createdAt
    ) {
    }
}
