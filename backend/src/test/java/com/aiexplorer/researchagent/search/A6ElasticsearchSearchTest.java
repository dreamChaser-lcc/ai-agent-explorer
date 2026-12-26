package com.aiexplorer.researchagent.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.aiexplorer.researchagent.application.service.l1Tag.TagRepository;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.search.ElasticsearchTagClient;
import com.aiexplorer.researchagent.infrastructure.search.SearchProperties;
import com.aiexplorer.researchagent.infrastructure.search.TagSearchDocument;
import com.aiexplorer.researchagent.infrastructure.search.TagSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A6 Elasticsearch 深度搜索与双写同步核心单元测试（零外部 ES 依赖）。
 */
class A6ElasticsearchSearchTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("1. 规范 Mapping 应开启 dynamic=strict 防字段爆炸并配置 name.keyword 子字段")
    @SuppressWarnings("unchecked")
    void shouldBuildStrictMappingWithTextAndKeywordMultiFields() {
        ElasticsearchTagClient client = new ElasticsearchTagClient(new SearchProperties(), objectMapper);
        Map<String, Object> body = client.buildIndexMappingBody();

        Map<String, Object> mappings = (Map<String, Object>) body.get("mappings");
        assertThat(mappings.get("dynamic")).isEqualTo("strict");

        Map<String, Object> props = (Map<String, Object>) mappings.get("properties");
        Map<String, Object> nameField = (Map<String, Object>) props.get("name");
        assertThat(nameField.get("type")).isEqualTo("text");
        assertThat((Map<String, Object>) nameField.get("fields")).containsKey("keyword");

        Map<String, Object> statusField = (Map<String, Object>) props.get("status");
        assertThat(statusField.get("type")).isEqualTo("keyword");
    }

    @Test
    @DisplayName("2. Bulk NDJSON 必须严格两行一条记录且以换行符结尾")
    void shouldBuildValidBulkNdjsonPayload() {
        ElasticsearchTagClient client = new ElasticsearchTagClient(new SearchProperties(), objectMapper);
        TagSearchDocument d1 = new TagSearchDocument("id-1", "Elasticsearch", "全文检索", "ACTIVE", 1, null, null);
        TagSearchDocument d2 = new TagSearchDocument("id-2", "Kafka", "事件同步", "ACTIVE", 1, null, null);

        String ndjson = client.buildBulkNdjson("research_tags", List.of(d1, d2));

        assertThat(ndjson).endsWith("\n");
        String[] lines = ndjson.split("\n");
        assertThat(lines).hasSize(4);
        assertThat(lines[0]).contains("\"index\"").contains("\"_index\":\"research_tags\"").contains("\"_id\":\"id-1\"");
        assertThat(lines[1]).contains("\"name\":\"Elasticsearch\"");
        assertThat(lines[2]).contains("\"_id\":\"id-2\"");
        assertThat(lines[3]).contains("\"name\":\"Kafka\"");
    }

    @Test
    @DisplayName("3. 检索 DSL 应正确组装 bool(must+filter)、highlight、terms aggs 与 search_after 游标")
    @SuppressWarnings("unchecked")
    void shouldBuildFullSearchDslWithBoolAggsHighlightAndSearchAfter() {
        ElasticsearchTagClient client = new ElasticsearchTagClient(new SearchProperties(), objectMapper);
        List<Object> cursor = TagSearchService.parseSearchAfter("1735200000000,tag-uuid-01");

        Map<String, Object> dsl = client.buildSearchDsl("倒排索引", "active", 5, cursor);

        assertThat(dsl.get("size")).isEqualTo(5);
        assertThat(dsl.get("track_total_hits")).isEqualTo(true);
        assertThat(dsl.get("search_after")).isEqualTo(List.of(1735200000000L, "tag-uuid-01"));

        Map<String, Object> query = (Map<String, Object>) dsl.get("query");
        Map<String, Object> bool = (Map<String, Object>) query.get("bool");
        assertThat(bool).containsKeys("must", "filter");
        assertThat(dsl).containsKeys("highlight", "aggs", "sort");
    }

    @Test
    @DisplayName("4. 非法 searchAfter 游标应快速拒绝并抛出明确参数错误")
    void shouldRejectInvalidSearchAfterCursor() {
        assertThatThrownBy(() -> TagSearchService.parseSearchAfter("not-a-number,uuid-1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("毫秒长整型");
        assertThatThrownBy(() -> TagSearchService.parseSearchAfter("only-one-part"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("格式错误");
    }

    @Test
    @DisplayName("5. Kafka 消费同步：CREATED/UPDATED 回查 PG 最新快照写 ES；DELETED 幂等删除 ES 文档")
    void shouldSyncFromEventUsingLatestDbSnapshotAndIdempotentDelete() {
        SearchProperties props = new SearchProperties();
        props.setEnabled(true);
        ElasticsearchTagClient esClient = mock(ElasticsearchTagClient.class);
        TagRepository tagRepository = mock(TagRepository.class);
        TagSearchService service = new TagSearchService(props, esClient, tagRepository);

        UUID tagId = UUID.randomUUID();
        TagEntity latest = new TagEntity();
        latest.setId(tagId);
        latest.setName("ES实战最新版");
        latest.setDescription("回查 PostgreSQL 获取权威最新描述");
        latest.setStatus("ACTIVE");
        latest.setVersion(3);
        latest.setCreateTime(OffsetDateTime.now());
        latest.setUpdateTime(OffsetDateTime.now());
        when(tagRepository.findById(tagId)).thenReturn(latest);

        // 模拟收到较旧版本的 UPDATED 事件 -> 回查 DB 拿到 v3 最新快照写入 ES
        TagChangedEvent updatedEvent = TagChangedEvent.of(TagChangedEvent.TYPE_UPDATED, tagId, "旧名称v1", 1);
        service.syncFromEvent(updatedEvent);
        verify(esClient).upsertDocument(
                eq(TagSearchDocument.fromEntity(latest)),
                eq(true));

        // 模拟收到 DELETED 事件 -> 幂等删除 ES 文档
        TagChangedEvent deletedEvent = TagChangedEvent.of(TagChangedEvent.TYPE_DELETED, tagId, "ES实战最新版", 3);
        service.syncFromEvent(deletedEvent);
        verify(esClient).deleteDocument(tagId.toString(), true);

        // 模拟收到 CREATED 但库里已被后续删除 -> 清理防幽灵文档，绝不写回 ES
        UUID ghostId = UUID.randomUUID();
        when(tagRepository.findById(ghostId)).thenReturn(null);
        service.syncFromEvent(TagChangedEvent.of(TagChangedEvent.TYPE_CREATED, ghostId, "已删标签", 0));
        verify(esClient).deleteDocument(ghostId.toString(), true);
        verify(esClient, never()).upsertDocument(any(TagSearchDocument.class), eq(false));
    }
}
