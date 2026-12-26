package com.aiexplorer.researchagent.api.controller.search;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aiexplorer.researchagent.api.vo.search.AnalyzeTokenVo;
import com.aiexplorer.researchagent.api.vo.search.TagReindexResultVo;
import com.aiexplorer.researchagent.api.vo.search.TagSearchResponseVo;
import com.aiexplorer.researchagent.infrastructure.search.TagSearchService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * A6 Elasticsearch 深度搜索、全量 Bulk 对账补偿与分词诊断接口。
 */
@Tag(name = "A6 Elasticsearch 深度搜索与双写同步", description = "支持 bool 复合查询、高亮、聚合分析、search_after 深分页、Bulk 全量对账与分词测试")
@RestController
@RequestMapping("/api/v1/search")
public class TagSearchController {

    private final TagSearchService tagSearchService;

    public TagSearchController(TagSearchService tagSearchService) {
        this.tagSearchService = tagSearchService;
    }

    @Operation(
            summary = "标签深度全文检索",
            description = "基于 ES bool(must + filter) + highlight + terms aggs + search_after 游标深分页检索标签文档。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "检索成功"),
            @ApiResponse(responseCode = "400", description = "searchAfter 游标格式非法")
    })
    @GetMapping("/tags")
    public TagSearchResponseVo searchTags(
            @Parameter(description = "全文检索关键词（匹配 name^2 与 description，可为空）")
            @RequestParam(required = false) String keyword,
            @Parameter(description = "状态精确过滤（ACTIVE / DISABLED，走 filter 缓存不打分）")
            @RequestParam(required = false) String status,
            @Parameter(description = "每页条数（1~50，默认 10）")
            @RequestParam(defaultValue = "10") int size,
            @Parameter(description = "search_after 游标，取自上一页返回的 nextSearchAfter（格式：<createTimeMillis>,<tagId>）")
            @RequestParam(required = false) String searchAfter) {
        return tagSearchService.searchTags(keyword, status, size, searchAfter);
    }

    @Operation(
            summary = "PostgreSQL -> ES 全量 Bulk 对账重建",
            description = "从 PostgreSQL 拉取全部标签并通过 ES _bulk API 一次性覆盖刷入，用于历史存量初始化与偶发不一致修复。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "全量对账重建完成")
    })
    @PostMapping("/tags/reindex")
    public TagReindexResultVo reindexAllTags() {
        return tagSearchService.reindexAllFromPostgres();
    }

    @Operation(
            summary = "ES 分词器实时拆词诊断（_analyze）",
            description = "对比不同分词器（如 standard / whitespace / keyword / ik_max_word）对中英文文本的切分结果。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "分词诊断成功")
    })
    @GetMapping("/analyze")
    public List<AnalyzeTokenVo> analyze(
            @Parameter(description = "待分词文本", required = true, example = "Elasticsearch 倒排索引与分布式搜索")
            @RequestParam String text,
            @Parameter(description = "ES 分词器名称（默认 standard，装 IK 插件后可用 ik_max_word / ik_smart）")
            @RequestParam(defaultValue = "standard") String analyzer) {
        return tagSearchService.analyzeText(analyzer, text);
    }
}
