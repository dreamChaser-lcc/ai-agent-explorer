package com.aiexplorer.researchagent.api.request.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * A9 RAG 知识文档分块入库请求 DTO。
 */
@Data
@Schema(description = "RAG 知识文档滑动分块与向量入库请求")
public class RagIngestRequestDto {

    @NotBlank(message = "docId 不能为空")
    @Size(max = 64, message = "docId 长度不能超过 64")
    @Schema(description = "文档业务唯一 ID（同 docId 重新入库会覆盖旧分块）", example = "doc-jvm-oom-guide")
    private String docId;

    @NotBlank(message = "docTitle 不能为空")
    @Size(max = 200, message = "docTitle 长度不能超过 200")
    @Schema(description = "文档标题", example = "JVM 内存溢出与 Arthas 线上排障手册")
    private String docTitle;

    @NotBlank(message = "content 不能为空")
    @Schema(description = "原始文档全文正文")
    private String content;

    @Min(value = 40, message = "chunkSize 最小为 40 字符")
    @Max(value = 2000, message = "chunkSize 最大为 2000 字符")
    @Schema(description = "单个分块的目标最大字符数（默认 180）", example = "180")
    private int chunkSize = 180;

    @Min(value = 0, message = "overlap 不能为负数")
    @Max(value = 400, message = "overlap 最大为 400 字符")
    @Schema(description = "相邻分块的重叠窗口字符数，防止上下文在句中被腰斩（默认 35）", example = "35")
    private int overlap = 35;
}
