package com.aiexplorer.researchagent.api.vo.search;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * PostgreSQL -> Elasticsearch 全量 Bulk 对账重建响应视图。
 */
@Schema(description = "全量 Bulk 对账重建结果")
public record TagReindexResultVo(
        @Schema(description = "目标 ES 索引名称", example = "research_tags")
        String indexName,
        @Schema(description = "本次批量刷入的标签文档数量", example = "12")
        int indexedCount,
        @Schema(description = "ES Bulk 执行是否包含部分文档失败", example = "false")
        boolean errors,
        @Schema(description = "ES 服务端执行耗时（毫秒）", example = "18")
        long tookMs) {
}
