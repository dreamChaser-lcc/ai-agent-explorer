package com.aiexplorer.researchagent.api.request.ai;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * A9 生产治理版 AI 对话请求 DTO（整合注入拦截、Tool 白名单、配额限流、主备降级与可选 RAG 增强）。
 */
@Data
@Schema(description = "生产治理版 AI 对话请求")
public class GovernedChatRequestDto {

    @NotBlank(message = "userId 不能为空")
    @Schema(description = "调用方用户或租户 ID（用于 Token 配额统计与成本审计）", example = "demo-user")
    private String userId = "demo-user";

    @NotBlank(message = "prompt 不能为空")
    @Schema(description = "用户提问内容", example = "请结合知识库总结线上 OOM 排查步骤")
    private String prompt;

    @Schema(description = "首选主模型名（默认 deepseek-v4-flash）", example = "deepseek-v4-flash")
    private String preferredModel = "deepseek-v4-flash";

    @Schema(description = "本次对话请求授权调用的工具列表（须全部在白名单内，如 rag_search/summarize）",
            example = "[\"rag_search\", \"summarize\"]")
    private List<String> requestedTools;

    @Schema(description = "是否自动检索本地 RAG 知识库并注入参考上下文（默认 true）", example = "true")
    private boolean useRag = true;

    @Schema(description = "是否模拟主模型超时/5xx 故障以验证自动切换备选模型降级（默认 false）", example = "false")
    private boolean simulatePrimaryFailure = false;

    @Min(value = 10, message = "dailyTokenQuota 最小为 10")
    @Max(value = 10000000, message = "dailyTokenQuota 最大为 10000000")
    @Schema(description = "本次校验使用的用户每日 Token 配额上限（默认 20000，测试限流时可传较小值如 100）", example = "20000")
    private long dailyTokenQuota = 20000L;
}
