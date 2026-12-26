package com.aiexplorer.researchagent.infrastructure.search;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * A6 Elasticsearch 8 REST 客户端封装（基于 Spring 6 原生 {@link RestClient}，零重型 SDK 依赖）。
 *
 * <p><b>刻意保留透明 JSON DSL 构造</b>，方便学习与面试复盘时一眼看懂：
 * <ul>
 *   <li>规范 Mapping：{@code text + .keyword} 多字段、{@code dynamic: "strict"} 防字段爆炸；</li>
 *   <li>幂等 Upsert / Delete：直接用数据库 {@code tagId} 作为 ES {@code _id}；</li>
 *   <li>Bulk 批量写入：严格遵循 NDJSON 换行分隔格式（每条命令一行 + 文档体一行，末尾换行）；</li>
 *   <li>深度检索 DSL：{@code bool(must + filter)} + {@code highlight} + {@code aggs} + {@code search_after} 深分页。</li>
 * </ul>
 * </p>
 */
@Slf4j
@Component
@EnableConfigurationProperties(SearchProperties.class)
public class ElasticsearchTagClient {

    private final SearchProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final AtomicBoolean indexEnsured = new AtomicBoolean(false);

    public ElasticsearchTagClient(SearchProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    /**
     * 幂等确保 {@code research_tags} 索引及规范 Mapping 已创建。
     */
    public void ensureIndexExists() {
        if (indexEnsured.get()) {
            return;
        }
        String index = properties.getTagIndex();
        boolean exists = Boolean.TRUE.equals(restClient.head()
                .uri("/{index}", index)
                .exchange((req, res) -> res.getStatusCode().is2xxSuccessful()));
        if (!exists) {
            try {
                restClient.put()
                        .uri("/{index}", index)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(buildIndexMappingBody())
                        .retrieve()
                        .toBodilessEntity();
                log.info("[A6-ES] 已自动创建规范索引与 Mapping: {}", index);
            } catch (RestClientResponseException ex) {
                // 并发首次初始化时，若其他线程抢先建好索引会返回 400 resource_already_exists_exception，视为幂等成功
                if (ex.getStatusCode().value() == 400
                        && ex.getResponseBodyAsString().contains("resource_already_exists_exception")) {
                    log.debug("[A6-ES] 索引 {} 已存在（并发幂等跳过）", index);
                } else {
                    throw ex;
                }
            }
        }
        indexEnsured.set(true);
    }

    /**
     * 构造规范索引 Settings + Mapping（防字段爆炸 + text/keyword 多字段）。
     */
    public Map<String, Object> buildIndexMappingBody() {
        Map<String, Object> settings = Map.of(
                "number_of_shards", 1,
                "number_of_replicas", 0);

        Map<String, Object> keywordSubField = Map.of(
                "type", "keyword",
                "ignore_above", 256);

        Map<String, Object> propertiesMap = new LinkedHashMap<>();
        propertiesMap.put("id", Map.of("type", "keyword"));
        // text 用于全文分词检索；.keyword 子字段用于精确匹配、排序与聚合
        propertiesMap.put("name", Map.of(
                "type", "text",
                "fields", Map.of("keyword", keywordSubField)));
        propertiesMap.put("description", Map.of("type", "text"));
        // 状态枚举天然不分词，用 keyword 走 filter 零打分缓存极快
        propertiesMap.put("status", Map.of("type", "keyword"));
        propertiesMap.put("version", Map.of("type", "integer"));
        propertiesMap.put("createTime", Map.of("type", "date"));
        propertiesMap.put("updateTime", Map.of("type", "date"));

        Map<String, Object> mappings = new LinkedHashMap<>();
        // 生产防“字段爆炸（Mapping Explosion）”红线：未声明的未知字段直接拒绝写入
        mappings.put("dynamic", "strict");
        mappings.put("properties", propertiesMap);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("settings", settings);
        root.put("mappings", mappings);
        return root;
    }

    /**
     * 幂等写入/更新单条标签文档（以 tagId 为 _id，配合 refresh=wait_for 保障演练立即可见）。
     */
    public void upsertDocument(TagSearchDocument doc, boolean refreshImmediately) {
        ensureIndexExists();
        String refreshMode = refreshImmediately ? "true" : "false";
        restClient.put()
                .uri("/{index}/_doc/{id}?refresh={refresh}", properties.getTagIndex(), doc.id(), refreshMode)
                .contentType(MediaType.APPLICATION_JSON)
                .body(doc)
                .retrieve()
                .toBodilessEntity();
    }

    /**
     * 幂等删除单条标签文档（ES 返回 404 视为已删，天然幂等）。
     */
    public void deleteDocument(String tagId, boolean refreshImmediately) {
        ensureIndexExists();
        String refreshMode = refreshImmediately ? "true" : "false";
        restClient.delete()
                .uri("/{index}/_doc/{id}?refresh={refresh}", properties.getTagIndex(), tagId, refreshMode)
                .exchange((req, res) -> {
                    HttpStatusCode status = res.getStatusCode();
                    if (status.is2xxSuccessful() || status.value() == 404) {
                        return null;
                    }
                    throw new IllegalStateException("删除 ES 文档失败，HTTP 状态码=" + status.value());
                });
    }

    /**
     * 组装 ES Bulk API 所需的 NDJSON 负载（两行一条指令，末尾必须带换行符 \n）。
     */
    public String buildBulkNdjson(String indexName, List<TagSearchDocument> documents) {
        StringBuilder sb = new StringBuilder();
        try {
            for (TagSearchDocument doc : documents) {
                Map<String, Object> action = Map.of(
                        "index", Map.of("_index", indexName, "_id", doc.id()));
                sb.append(objectMapper.writeValueAsString(action)).append('\n');
                sb.append(objectMapper.writeValueAsString(doc)).append('\n');
            }
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("序列化 ES Bulk NDJSON 失败", e);
        }
        return sb.toString();
    }

    /**
     * 批量全量同步文档（对账补偿 / 历史存量初始化），返回 ES 原始响应 JSON。
     */
    public JsonNode bulkUpsert(List<TagSearchDocument> documents) {
        ensureIndexExists();
        if (documents.isEmpty()) {
            return objectMapper.createObjectNode().put("errors", false).put("took", 0);
        }
        String ndjson = buildBulkNdjson(properties.getTagIndex(), documents);
        String raw = restClient.post()
                .uri("/_bulk?refresh=true")
                .contentType(MediaType.parseMediaType("application/x-ndjson"))
                .body(ndjson)
                .retrieve()
                .body(String.class);
        return readTree(raw);
    }

    /**
     * 组装深度检索 DSL：bool(must + filter) + highlight + aggs + search_after 游标深分页。
     *
     * @param keyword     全文检索词（可空，空则 match_all）
     * @param status      精确状态过滤（走 filter 不参与打分且命中 Bitset 缓存）
     * @param size        每页条数
     * @param searchAfter 上一页最后一条的 sort 游标 [createTimeMillis, id]（可空）
     */
    public Map<String, Object> buildSearchDsl(
            String keyword, String status, int size, List<Object> searchAfter) {
        Map<String, Object> boolQuery = new LinkedHashMap<>();

        if (keyword != null && !keyword.isBlank()) {
            // multi_match 同时在 name（权重 ×2）与 description 上全文检索
            Map<String, Object> multiMatch = Map.of(
                    "multi_match", Map.of(
                            "query", keyword.trim(),
                            "fields", List.of("name^2", "description")));
            boolQuery.put("must", List.of(multiMatch));
        } else {
            boolQuery.put("must", List.of(Map.of("match_all", Map.of())));
        }

        if (status != null && !status.isBlank()) {
            // filter 阶段不计算 BM25 相关性分数，可被 ES 自动缓存为 Roaring Bitmap
            boolQuery.put("filter", List.of(Map.of("term", Map.of("status", status.trim().toUpperCase()))));
        }

        // 稳定排序键：按时间倒序 + 唯一主键 id 升序打破并列，作为 search_after 游标基石
        List<Map<String, Object>> sort = List.of(
                Map.of("createTime", Map.of("order", "desc", "missing", "_last")),
                Map.of("id", Map.of("order", "asc")));

        // 命中词高亮标记
        Map<String, Object> highlight = Map.of(
                "pre_tags", List.of("<mark>"),
                "post_tags", List.of("</mark>"),
                "fields", Map.of(
                        "name", Map.of(),
                        "description", Map.of()));

        // 按状态做桶聚合（统计 ACTIVE / DISABLED 各自数量）
        Map<String, Object> aggs = Map.of(
                "by_status", Map.of(
                        "terms", Map.of("field", "status", "size", 10)));

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("size", Math.max(1, Math.min(size, 50)));
        root.put("track_total_hits", true);
        root.put("query", Map.of("bool", boolQuery));
        root.put("sort", sort);
        root.put("highlight", highlight);
        root.put("aggs", aggs);
        if (searchAfter != null && !searchAfter.isEmpty()) {
            root.put("search_after", searchAfter);
        }
        return root;
    }

    /**
     * 执行深度检索请求并返回 ES 原始 JSON 响应。
     */
    public JsonNode search(String keyword, String status, int size, List<Object> searchAfter) {
        ensureIndexExists();
        Map<String, Object> dsl = buildSearchDsl(keyword, status, size, searchAfter);
        String raw = restClient.post()
                .uri("/{index}/_search", properties.getTagIndex())
                .contentType(MediaType.APPLICATION_JSON)
                .body(dsl)
                .retrieve()
                .body(String.class);
        return readTree(raw);
    }

    /**
     * 调用 ES {@code /_analyze} 接口直观展示分词器拆词过程。
     */
    public List<JsonNode> analyze(String analyzer, String text) {
        Map<String, Object> body = Map.of(
                "analyzer", (analyzer == null || analyzer.isBlank()) ? "standard" : analyzer.trim(),
                "text", text == null ? "" : text);
        String raw = restClient.post()
                .uri("/_analyze")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);
        JsonNode root = readTree(raw);
        List<JsonNode> tokens = new ArrayList<>();
        JsonNode array = root.path("tokens");
        if (array.isArray()) {
            array.forEach(tokens::add);
        }
        return tokens;
    }

    private JsonNode readTree(String raw) {
        try {
            return objectMapper.readTree(raw);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("解析 ES 响应 JSON 失败", e);
        }
    }
}
