package com.aiexplorer.researchagent.api.vo.ai;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A9 SSE 流式会话治理状态查询 VO（用于观测断线取消省下的 Token 数与续传进度）。
 */
@Schema(description = "SSE 流式推理会话状态与省 Token 统计")
public record StreamSessionStatusVo(
        @Schema(description = "流会话 ID", example = "stream-demo-1")
        String streamId,

        @Schema(description = "计划总分块数", example = "12")
        int plannedChunks,

        @Schema(description = "实际已生成并推送的分块数", example = "4")
        int emittedChunks,

        @Schema(description = "是否因客户端提前断开而触发了服务端推理取消", example = "true")
        boolean cancelledByClient,

        @Schema(description = "是否已全部生成完毕", example = "false")
        boolean completed,

        @Schema(description = "因断线及时中止推理而省下的估算 Token 数", example = "64")
        int savedTokens,

        @Schema(description = "首字响应延迟 TTFT（毫秒）", example = "42")
        long ttftMs
) {
}
