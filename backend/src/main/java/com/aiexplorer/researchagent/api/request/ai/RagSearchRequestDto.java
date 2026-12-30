package com.aiexplorer.researchagent.api.request.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * A9 RAG 混合检索请求 DTO。
 */
@Data
@Schema(description = "RAG 知识库混合检索请求（支持 BM25 + 向量 + RRF 重排）")
public class RagSearchRequestDto {

    @NotBlank(message = "query 不能为空")
    @Schema(description = "用户检索问题或关键词", example = "线上服务内存溢出怎么用 Arthas 排查？")
    private String query;

    @Min(value = 1, message = "topK 最小为 1")
    @Max(value = 20, message = "topK 最大为 20")
    @Schema(description = "返回最相关的前 K 条分块（默认 3）", example = "3")
    private int topK = 3;

    @Schema(description = "检索模式：hybrid（默认，BM25+向量+RRF重排）/ bm25（纯关键词）/ vector（纯向量余弦）",
            example = "hybrid", allowableValues = {"hybrid", "bm25", "vector"})
    private String mode = "hybrid";
}
