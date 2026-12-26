package com.aiexplorer.researchagent.api.vo.search;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Elasticsearch 标签全文检索单条命中结果视图。
 */
@Schema(description = "标签搜索单条命中项（含高亮片段与 search_after 排序游标）")
public record TagSearchHitVo(
        @Schema(description = "标签 ID（同时作为 ES _id）", example = "550e8400-e29b-41d4-a716-446655440000")
        String id,
        @Schema(description = "标签原始名称", example = "分布式事务实战")
        String name,
        @Schema(description = "标签原始描述", example = "基于 Outbox 本地消息表与 Kafka 实现最终一致性")
        String description,
        @Schema(description = "标签状态（keyword 精确过滤）", example = "ACTIVE")
        String status,
        @Schema(description = "乐观锁版本号", example = "1")
        Integer version,
        @Schema(description = "创建时间 ISO-8601 字符串")
        String createTime,
        @Schema(description = "BM25 相关性评分（使用显式 sort 时可为空）")
        Double score,
        @Schema(description = "名称高亮结果（命中词包裹 <mark>）", example = "<mark>分布式</mark>事务实战")
        String highlightedName,
        @Schema(description = "描述高亮结果（命中词包裹 <mark>）")
        String highlightedDescription,
        @Schema(description = "该条文档对应的排序键值 [createTimeMillis, id]")
        List<String> sortValues) {
}
