package com.aiexplorer.researchagent.api.vo.ai;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A9 RAG 混合检索响应 VO（透明返回 BM25、向量余弦相似度与 RRF 融合得分）。
 */
@Schema(description = "RAG 混合检索结果汇总")
public record RagSearchResponseVo(
        @Schema(description = "用户检索词", example = "线上服务内存溢出怎么用 Arthas 排查？")
        String query,

        @Schema(description = "实际执行的检索模式（hybrid / bm25 / vector）", example = "hybrid")
        String mode,

        @Schema(description = "参与检索的知识库总分块数", example = "6")
        int totalCandidates,

        @Schema(description = "检索耗时（毫秒）", example = "4")
        long elapsedMs,

        @Schema(description = "按最终相关性得分降序排列的 Top-K 命中分块")
        List<RagSearchHitVo> hits
) {
    @Schema(description = "单条 RAG 检索命中分块及各路打分明细")
    public record RagSearchHitVo(
            @Schema(description = "分块 ID")
            UUID chunkId,
            @Schema(description = "所属文档 ID", example = "doc-jvm-oom-guide")
            String docId,
            @Schema(description = "所属文档标题", example = "JVM 内存溢出与 Arthas 线上排障手册")
            String docTitle,
            @Schema(description = "分块序号", example = "0")
            int chunkIndex,
            @Schema(description = "BM25 关键词相关性得分（越高越精确匹配字面词）", example = "4.8213")
            double bm25Score,
            @Schema(description = "向量余弦相似度得分（0~1，越高语义越相近）", example = "0.7345")
            double vectorScore,
            @Schema(description = "RRF 倒数排名融合最终得分（1/(60+bm25Rank) + 1/(60+vectorRank)）", example = "0.0328")
            double rrfScore,
            @Schema(description = "BM25 路排名（0 表示未命中关键词）", example = "1")
            int bm25Rank,
            @Schema(description = "向量路排名", example = "1")
            int vectorRank,
            @Schema(description = "命中的分块正文内容")
            String content
    ) {
    }
}
