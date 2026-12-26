package com.aiexplorer.researchagent.api.vo.search;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * ES {@code _analyze} 分词结果单个词元视图。
 */
@Schema(description = "分词器切分出的单个词元（Token）")
public record AnalyzeTokenVo(
        @Schema(description = "切分出的词元文本", example = "elasticsearch")
        String token,
        @Schema(description = "词元在原文中的起始字符偏移", example = "0")
        int startOffset,
        @Schema(description = "词元在原文中的结束字符偏移", example = "13")
        int endOffset,
        @Schema(description = "词元顺序位置（用于短语匹配与位置高亮）", example = "0")
        int position) {
}
