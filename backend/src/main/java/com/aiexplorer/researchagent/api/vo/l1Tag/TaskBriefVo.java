package com.aiexplorer.researchagent.api.vo.l1Tag;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 任务简要视图（L3："标签下的任务"列表用）。
 *
 * <p>为什么不用完整 `TaskSummaryResponse`：列表只需展示这几个字段，
 * 精简 VO 减小响应体积、字段契约清晰。</p>
 */
@Schema(name = "TaskBriefVo", description = "任务简要视图（标签下的任务列表项）")
public record TaskBriefVo(

        @Schema(description = "任务 id（UUID）", example = "7a600528-fcb4-4e57-88ab-925715417c41")
        String id,

        @Schema(description = "任务编号", example = "TASK-001")
        String taskNo,

        @Schema(description = "任务标题", example = "研究 Kafka 幂等消费")
        String title,

        @Schema(description = "任务状态", example = "COMPLETED")
        String status,

        @Schema(description = "创建时间（ISO-8601）", example = "2026-12-05T20:39:56+08:00")
        String createdAt) {
}
