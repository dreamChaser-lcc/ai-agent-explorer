package com.aiexplorer.researchagent.api.vo.ai;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A9 RAG 文档分块入库响应 VO。
 */
@Schema(description = "RAG 文档滑动分块入库结果")
public record RagIngestVo(
        @Schema(description = "文档唯一 ID", example = "doc-jvm-oom-guide")
        String docId,

        @Schema(description = "文档标题", example = "JVM 内存溢出与 Arthas 线上排障手册")
        String docTitle,

        @Schema(description = "切分生成的分块总数", example = "3")
        int chunkCount,

        @Schema(description = "所有分块的估算 Token 总数", example = "215")
        int totalTokens,

        @Schema(description = "向量维度（固定 64 维 L2 归一化语义向量）", example = "64")
        int embeddingDimensions,

        @Schema(description = "各分块预览摘要")
        List<ChunkPreviewVo> chunks
) {
    @Schema(description = "单个知识分块预览")
    public record ChunkPreviewVo(
            @Schema(description = "分块序号（从 0 开始）", example = "0")
            int chunkIndex,
            @Schema(description = "字符长度", example = "172")
            int charLength,
            @Schema(description = "估算 Token 数", example = "86")
            int tokenCount,
            @Schema(description = "分块内容预览（前 80 字）")
            String preview
    ) {
    }
}
