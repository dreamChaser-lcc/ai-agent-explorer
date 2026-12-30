package com.aiexplorer.researchagent.api.vo.ai;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A9 生产治理版 AI 对话响应 VO。
 */
@Schema(description = "生产治理版 AI 对话响应（含模型路由、降级标识、Token 账单与 RAG 引用）")
public record GovernedChatVo(
        @Schema(description = "最终生成的回答内容")
        String answer,

        @Schema(description = "请求指定的首选主模型", example = "deepseek-v4-flash")
        String requestedModel,

        @Schema(description = "实际完成推理的模型（主模型故障时为备选模型）", example = "qwen-turbo-fallback")
        String actualModel,

        @Schema(description = "是否触发了主模型超时/故障降级路由", example = "true")
        boolean degraded,

        @Schema(description = "降级原因说明（未降级时为 null）", example = "主模型 deepseek-v4-flash 模拟超时，已自动切换备选模型")
        String degradeReason,

        @Schema(description = "输入提示词 Token 数（含 RAG 引用上下文）", example = "128")
        int promptTokens,

        @Schema(description = "模型生成输出 Token 数", example = "74")
        int completionTokens,

        @Schema(description = "本次请求总 Token 数", example = "202")
        int totalTokens,

        @Schema(description = "本次调用估算费用（USD）", example = "0.000182")
        double estimatedCostUsd,

        @Schema(description = "本次调用后用户今日已消耗总 Token", example = "202")
        long dailyTokensUsed,

        @Schema(description = "用户今日 Token 配额上限", example = "20000")
        long dailyTokenQuota,

        @Schema(description = "通过白名单校验的工具列表")
        List<String> allowedTools,

        @Schema(description = "本次 RAG 混合检索召回并注入提示词的参考片段")
        List<RagSearchResponseVo.RagSearchHitVo> ragReferences,

        @Schema(description = "关联链路 TraceId（若已启用追踪）")
        String traceId
) {
}
