package com.aiexplorer.researchagent.api.vo.search;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Elasticsearch 标签深度搜索响应视图（含聚合桶与 search_after 下一页游标）。
 */
@Schema(description = "标签深度搜索响应（含命中高亮、状态聚合统计与深分页游标）")
public record TagSearchResponseVo(
        @Schema(description = "查询的 ES 索引名", example = "research_tags")
        String indexName,
        @Schema(description = "命中总条数（track_total_hits=true 精确计数）", example = "8")
        long total,
        @Schema(description = "ES 查询耗时（毫秒）", example = "5")
        long tookMs,
        @Schema(description = "当前页命中文档列表")
        List<TagSearchHitVo> hits,
        @Schema(description = "按状态分桶聚合统计结果（如 ACTIVE -> 6, DISABLED -> 2）")
        Map<String, Long> statusBuckets,
        @Schema(description = "下一页 search_after 游标（格式：<createTimeMillis>,<tagId>；无下一页时为 null）")
        String nextSearchAfter) {
}
