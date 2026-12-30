package com.aiexplorer.researchagent.api.controller.ai;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.aiexplorer.researchagent.api.request.ai.GovernedChatRequestDto;
import com.aiexplorer.researchagent.api.request.ai.RagIngestRequestDto;
import com.aiexplorer.researchagent.api.request.ai.RagSearchRequestDto;
import com.aiexplorer.researchagent.api.vo.ai.GovernedChatVo;
import com.aiexplorer.researchagent.api.vo.ai.RagIngestVo;
import com.aiexplorer.researchagent.api.vo.ai.RagSearchResponseVo;
import com.aiexplorer.researchagent.api.vo.ai.StreamSessionStatusVo;
import com.aiexplorer.researchagent.api.vo.ai.TokenAuditSummaryVo;
import com.aiexplorer.researchagent.application.service.ai.A9AiGovernanceService;
import com.aiexplorer.researchagent.application.service.ai.A9AiStreamGovernanceService;
import com.aiexplorer.researchagent.application.service.ai.A9RagHybridSearchService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * A9 AI + Java Agent 生产化加分项控制器。
 *
 * <p>集中暴露三大生产级能力：</p>
 * <ol>
 *   <li><b>混合检索 RAG</b>：滑动重叠分块入库 + BM25 关键词 + 向量余弦相似度 + RRF 融合重排；</li>
 *   <li><b>LLM 生产治理</b>：Prompt 注入拦截（400）+ Tool Call 白名单沙箱（403）+ Token 配额限流（429）+ 主备模型降级 + 成本审计；</li>
 *   <li><b>SSE 流式治理</b>：有界背压线程池 + {@code Last-Event-ID} 断点续传 + 客户端断线秒停推理省 Token + TTFT 指标。</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/v1/ai")
@Tag(name = "A9 AI Agent 生产治理", description = "混合检索 RAG（BM25+向量+RRF）、SSE 断线取消与续传、Token 配额审计、主备降级与 Prompt 安全防线")
public class A9AiProductionController {

    private final A9RagHybridSearchService ragService;
    private final A9AiGovernanceService governanceService;
    private final A9AiStreamGovernanceService streamService;

    public A9AiProductionController(
            A9RagHybridSearchService ragService,
            A9AiGovernanceService governanceService,
            A9AiStreamGovernanceService streamService) {
        this.ragService = ragService;
        this.governanceService = governanceService;
        this.streamService = streamService;
    }

    /** 1. RAG 文档滑动分块与向量入库。 */
    @PostMapping("/rag/ingest")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            summary = "RAG 文档滑动分块与向量入库",
            description = "将原始文档按 chunkSize + overlap 自然边界切分为多段知识块，生成 64 维 L2 归一化语义向量并幂等持久化至 a9_rag_chunk。")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "分块入库成功"),
            @ApiResponse(responseCode = "400", description = "请求参数校验失败")
    })
    public RagIngestVo ingestDocument(@Valid @RequestBody RagIngestRequestDto request) {
        return ragService.ingestDocument(request);
    }

    /** 2. RAG 混合检索（BM25 + 向量余弦 + RRF 重排）。 */
    @PostMapping("/rag/search")
    @Operation(
            summary = "RAG 混合检索（BM25 + 向量余弦 + RRF 融合重排）",
            description = "支持 hybrid / bm25 / vector 三种检索模式，返回各路原始得分、排名与 RRF 融合分，直观对比纯关键词、纯向量与混合召回差异。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "检索成功")
    })
    public RagSearchResponseVo searchRag(@Valid @RequestBody RagSearchRequestDto request) {
        return ragService.search(request);
    }

    /** 3. 清理指定 RAG 知识文档分块。 */
    @DeleteMapping("/rag/docs/{docId}")
    @Operation(summary = "删除指定 RAG 文档的全部知识分块", description = "用于演练后恢复纯净知识库或文档下线。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "删除成功，返回删除的分块条数")
    })
    public Map<String, Object> deleteRagDoc(
            @Parameter(description = "文档唯一 ID", required = true) @PathVariable String docId) {
        int deleted = ragService.deleteDocument(docId);
        return Map.of("docId", docId, "deletedChunks", deleted);
    }

    /** 4. 生产治理版 AI 对话（注入防护 + Tool 沙箱 + 配额限流 + 主备降级 + RAG 引用 + Token 审计）。 */
    @PostMapping("/chat/governed")
    @Operation(
            summary = "生产治理版 AI 对话（安全/配额/降级/RAG 全链路）",
            description = "依次执行：Prompt 注入拦截(400) -> Tool 白名单沙箱(403) -> 24h Token 配额校验(429) -> RAG 混合召回 -> 主备模型路由降级 -> Token 成本审计入库与 Prometheus 指标上报。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "对话成功（含主模型或降级备选模型结果与 Token 账单）"),
            @ApiResponse(responseCode = "400", description = "命中 Prompt 注入安全防线（PROMPT_INJECTION_DETECTED）"),
            @ApiResponse(responseCode = "403", description = "请求了白名单外的危险工具（TOOL_NOT_ALLOWED）"),
            @ApiResponse(responseCode = "429", description = "用户 Token 配额已用尽（TOKEN_QUOTA_EXCEEDED）")
    })
    public GovernedChatVo governedChat(@Valid @RequestBody GovernedChatRequestDto request) {
        return governanceService.governedChat(request);
    }

    /** 5. 查询用户 Token 用量与成本审计明细。 */
    @GetMapping("/audit/tokens/{userId}")
    @Operation(summary = "查询用户 AI Token 消耗与成本审计汇总", description = "返回近 24 小时总消耗 Token、估算 USD 费用及最近调用明细。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功")
    })
    public TokenAuditSummaryVo getUserTokenAudit(
            @Parameter(description = "用户或租户 ID", required = true) @PathVariable String userId,
            @Parameter(description = "最多返回最近多少条明细（默认 10）") @RequestParam(defaultValue = "10") int limit) {
        return governanceService.getUserTokenAudit(userId, limit);
    }

    /** 6. 清理指定用户的 Token 审计记录（重置配额或演练清理）。 */
    @DeleteMapping("/audit/tokens/{userId}")
    @Operation(summary = "清理指定用户的 Token 审计记录", description = "用于演练测试重置用户配额或清理临时演示数据。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "清理完成")
    })
    public Map<String, Object> clearUserTokenAudit(
            @Parameter(description = "用户或租户 ID", required = true) @PathVariable String userId) {
        int deleted = governanceService.clearUserAudit(userId);
        return Map.of("userId", userId, "deletedRecords", deleted);
    }

    /** 7. SSE 流式推理（支持 Last-Event-ID 断点续传 + 断线秒停推理省 Token + TTFT 指标）。 */
    @GetMapping(value = "/stream/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(
            summary = "AI 流式 SSE 推理（支持 Last-Event-ID 续传与断线取消省 Token）",
            description = "带事件编号与短期缓冲的 SSE 流式接口：客户端携带 Last-Event-ID 重连自动从断点续吐；客户端中途断开或调用 cancel 接口时服务端秒级掐断剩余 Token 生成并记录节省量。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "建立 text/event-stream 流式连接成功")
    })
    public SseEmitter streamChat(
            @Parameter(description = "流会话 ID（不传自动生成；重连续传时传同一个 streamId）")
            @RequestParam(required = false) String streamId,
            @Parameter(description = "提问内容", example = "什么是混合检索 RAG？")
            @RequestParam(defaultValue = "AI Agent 生产化治理") String prompt,
            @Parameter(description = "调用方用户 ID", example = "demo-user")
            @RequestParam(defaultValue = "demo-user") String userId,
            @Parameter(description = "计划吐出的分块数（2~30，默认 8）", example = "8")
            @RequestParam(defaultValue = "8") int totalChunks,
            @Parameter(description = "每块生成间隔毫秒（10~500，默认 60）", example = "60")
            @RequestParam(defaultValue = "60") long chunkDelayMs,
            @Parameter(description = "浏览器 EventSource 自动携带的断线续传头 Last-Event-ID")
            @RequestHeader(value = "Last-Event-ID", required = false) Integer headerLastEventId,
            @Parameter(description = "查询参数兜底的断点续传事件 ID（便于 Swagger/curl 演示）")
            @RequestParam(required = false) Integer lastEventId) {
        String resolvedStreamId = (streamId == null || streamId.isBlank())
                ? "stream-" + UUID.randomUUID().toString().substring(0, 8)
                : streamId.trim();
        Integer effectiveLastId = headerLastEventId != null ? headerLastEventId : lastEventId;
        return streamService.streamChat(resolvedStreamId, prompt, userId, effectiveLastId, totalChunks, chunkDelayMs);
    }

    /** 8. 主动取消指定 SSE 流式推理（对应前端“停止生成”按钮）。 */
    @PostMapping("/stream/{streamId}/cancel")
    @Operation(summary = "主动停止指定 SSE 流式推理", description = "模拟前端点击“停止生成”按钮，服务端立即终止剩余分块生成并统计省下的 Token。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "已发送取消信号")
    })
    public Map<String, Object> cancelStream(
            @Parameter(description = "流会话 ID", required = true) @PathVariable String streamId) {
        boolean cancelled = streamService.cancelStream(streamId);
        return Map.of("streamId", streamId, "cancelSignalSent", cancelled);
    }

    /** 9. 查询 SSE 流会话状态（含已推块数、是否断线取消与节省的 Token 数）。 */
    @GetMapping("/stream/{streamId}/status")
    @Operation(summary = "查询 SSE 流会话状态与省 Token 统计", description = "观测客户端断线后服务端是否真正停止了剩余生成，以及省下了多少估算 Token。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功")
    })
    public StreamSessionStatusVo getStreamStatus(
            @Parameter(description = "流会话 ID", required = true) @PathVariable String streamId) {
        return streamService.getStreamStatus(streamId);
    }
}
