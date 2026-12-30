package com.aiexplorer.researchagent.api.vo.observability;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单个标签及其关联任务数统计 VO（A8 可观测与性能压测对比接口返回项）。
 */
@Schema(description = "单个标签及关联任务统计信息")
public record TagSummaryStatVo(
        @Schema(description = "标签唯一标识", example = "550e8400-e29b-41d4-a716-446655440000")
        UUID tagId,

        @Schema(description = "标签名称", example = "ai-agent")
        String tagName,

        @Schema(description = "标签状态", example = "ENABLED")
        String status,

        @Schema(description = "关联研究任务数", example = "3")
        long taskCount
) {
}
