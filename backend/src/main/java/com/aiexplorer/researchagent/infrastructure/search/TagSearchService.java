package com.aiexplorer.researchagent.infrastructure.search;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.aiexplorer.researchagent.api.vo.search.AnalyzeTokenVo;
import com.aiexplorer.researchagent.api.vo.search.TagReindexResultVo;
import com.aiexplorer.researchagent.api.vo.search.TagSearchHitVo;
import com.aiexplorer.researchagent.api.vo.search.TagSearchResponseVo;
import com.aiexplorer.researchagent.application.service.l1Tag.TagRepository;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * A6 标签深度搜索与双写同步业务编排服务。
 */
@Slf4j
@Service
public class TagSearchService {

    private final SearchProperties properties;
    private final ElasticsearchTagClient esClient;
    private final TagRepository tagRepository;

    public TagSearchService(
            SearchProperties properties,
            ElasticsearchTagClient esClient,
            TagRepository tagRepository) {
        this.properties = properties;
        this.esClient = esClient;
        this.tagRepository = tagRepository;
    }

    /**
     * 消费来自 Kafka 的标签变更事件，执行“回查权威库快照 + 幂等写/删 ES”。
     *
     * <p><b>为什么 CREATED/UPDATED 要回查 PostgreSQL 再写 ES？</b>
     * 防止高并发或重试期间旧消息晚到覆盖新状态；以 DB 当前最新快照为准，配合 {@code _id=tagId} 实现天然幂等。</p>
     */
    public void syncFromEvent(TagChangedEvent event) {
        if (event == null || event.tagId() == null || event.tagId().isBlank()) {
            return;
        }
        if (TagChangedEvent.TYPE_DELETED.equalsIgnoreCase(event.eventType())) {
            esClient.deleteDocument(event.tagId(), true);
            log.info("[A6-ES-Sync] 已同步删除 ES 文档 tagId={} eventId={}", event.tagId(), event.eventId());
            return;
        }

        TagEntity latest = null;
        try {
            latest = tagRepository.findById(UUID.fromString(event.tagId()));
        } catch (IllegalArgumentException ex) {
            log.warn("[A6-ES-Sync] 事件 tagId 不是合法 UUID，跳过回查: {}", event.tagId());
        }

        if (latest == null) {
            // 若数据库已经删掉该标签，保证 ES 侧也同步清理，绝不残留幽灵文档
            esClient.deleteDocument(event.tagId(), true);
            log.info("[A6-ES-Sync] 库中已无 tagId={}，执行 ES 清理防幽灵数据", event.tagId());
            return;
        }

        esClient.upsertDocument(TagSearchDocument.fromEntity(latest), true);
        log.info("[A6-ES-Sync] 已同步写入 ES 文档 tagId={} name={} version={}",
                latest.getId(), latest.getName(), latest.getVersion());
    }

    /**
     * 全量对账补偿：从 PostgreSQL 拉取全部标签并通过 ES {@code _bulk} 一次性刷入对齐。
     */
    public TagReindexResultVo reindexAllFromPostgres() {
        ensureEnabled();
        List<TagEntity> allEntities = tagRepository.findAll();
        List<TagSearchDocument> docs = allEntities.stream()
                .map(TagSearchDocument::fromEntity)
                .toList();
        JsonNode resp = esClient.bulkUpsert(docs);
        boolean errors = resp.path("errors").asBoolean(false);
        long tookMs = resp.path("took").asLong(0L);
        log.info("[A6-ES-Reindex] 全量 Bulk 对账完成 index={} count={} errors={} tookMs={}",
                properties.getTagIndex(), docs.size(), errors, tookMs);
        return new TagReindexResultVo(properties.getTagIndex(), docs.size(), errors, tookMs);
    }

    /**
     * 执行深度全文检索（支持 bool 过滤、关键词高亮、状态聚合与 search_after 游标深分页）。
     *
     * @param searchAfterCursor 逗号分隔的游标字符串，格式：{@code "<createTimeEpochMillis>,<id>"}
     */
    public TagSearchResponseVo searchTags(String keyword, String status, int size, String searchAfterCursor) {
        ensureEnabled();
        List<Object> searchAfter = parseSearchAfter(searchAfterCursor);
        JsonNode root = esClient.search(keyword, status, size, searchAfter);

        long tookMs = root.path("took").asLong(0L);
        long total = root.path("hits").path("total").path("value").asLong(0L);

        List<TagSearchHitVo> hitVos = new ArrayList<>();
        String nextCursor = null;
        for (JsonNode hit : root.path("hits").path("hits")) {
            JsonNode src = hit.path("_source");
            JsonNode hl = hit.path("highlight");
            String hlName = firstHighlight(hl, "name", src.path("name").asText(null));
            String hlDesc = firstHighlight(hl, "description", src.path("description").asText(null));

            List<String> sortValues = new ArrayList<>();
            for (JsonNode sv : hit.path("sort")) {
                sortValues.add(sv.asText());
            }
            if (sortValues.size() == 2) {
                nextCursor = sortValues.get(0) + "," + sortValues.get(1);
            }

            hitVos.add(new TagSearchHitVo(
                    src.path("id").asText(hit.path("_id").asText()),
                    src.path("name").asText(null),
                    src.path("description").asText(null),
                    src.path("status").asText(null),
                    src.path("version").isMissingNode() ? null : src.path("version").asInt(),
                    src.path("createTime").asText(null),
                    hit.path("_score").isNumber() ? hit.path("_score").asDouble() : null,
                    hlName,
                    hlDesc,
                    sortValues));
        }

        Map<String, Long> statusBuckets = new LinkedHashMap<>();
        for (JsonNode bucket : root.path("aggregations").path("by_status").path("buckets")) {
            statusBuckets.put(bucket.path("key").asText(), bucket.path("doc_count").asLong());
        }

        return new TagSearchResponseVo(
                properties.getTagIndex(),
                total,
                tookMs,
                hitVos,
                statusBuckets,
                hitVos.size() < size ? null : nextCursor);
    }

    /**
     * 调用 ES 分词器分析文本拆词结果。
     */
    public List<AnalyzeTokenVo> analyzeText(String analyzer, String text) {
        ensureEnabled();
        return esClient.analyze(analyzer, text).stream()
                .map(node -> new AnalyzeTokenVo(
                        node.path("token").asText(),
                        node.path("start_offset").asInt(),
                        node.path("end_offset").asInt(),
                        node.path("position").asInt()))
                .toList();
    }

    /**
     * 解析 {@code searchAfter} 游标：{@code "<epochMillis>,<uuid>"}。
     * 注意时间字段在 ES 排序值中为长整型 epoch 毫秒，必须按 Long 传回，否则报类型不匹配。
     */
    public static List<Object> parseSearchAfter(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return List.of();
        }
        String[] parts = cursor.trim().split(",", 2);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalArgumentException("searchAfter 游标格式错误，应为 '<createTimeMillis>,<tagId>'");
        }
        try {
            long tsMillis = Long.parseLong(parts[0].trim());
            return List.of(tsMillis, parts[1].trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("searchAfter 第一段时间戳必须为毫秒长整型: " + parts[0]);
        }
    }

    private static String firstHighlight(JsonNode highlightNode, String field, String fallback) {
        JsonNode arr = highlightNode.path(field);
        if (arr.isArray() && !arr.isEmpty()) {
            return arr.get(0).asText();
        }
        return fallback;
    }

    private void ensureEnabled() {
        if (!properties.isEnabled()) {
            throw new IllegalStateException(
                    "Elasticsearch 搜索模块未开启（app.search.enabled=false）。请先启动 research-elasticsearch 并将 app.search.enabled 设为 true。");
        }
    }
}
